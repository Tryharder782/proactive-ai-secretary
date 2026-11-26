use chrono::Utc;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use std::time::{Duration, Instant};
use tokio::sync::RwLock;
use url::Url;

use crate::config::{AppSettings, RoutingMode};

const LOCAL_PROBE_TIMEOUT_MS: u64 = 450;
const GCP_PROBE_TIMEOUT_MS: u64 = 4000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ActiveNode {
    Local,
    Gcp,
    Offline,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct NodeProbe {
    pub reachable: bool,
    pub latency_ms: Option<u64>,
    pub status_code: Option<u16>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RoutingSnapshot {
    pub mode: RoutingMode,
    pub active_node: ActiveNode,
    pub active_base_url: Option<String>,
    pub local_health: NodeProbe,
    pub gcp_health: NodeProbe,
    pub checked_at_ms: i64,
}

pub struct AdaptiveRouter {
    settings: RwLock<AppSettings>,
    snapshot: RwLock<RoutingSnapshot>,
}

impl AdaptiveRouter {
    pub fn new(settings: AppSettings) -> Self {
        let initial_node = match settings.routing_mode {
            RoutingMode::Auto | RoutingMode::Local => ActiveNode::Local,
            RoutingMode::Gcp => ActiveNode::Gcp,
        };
        let initial_url = match initial_node {
            ActiveNode::Local => Some(settings.local_url.clone()),
            ActiveNode::Gcp => Some(settings.gcp_url.clone()),
            ActiveNode::Offline => None,
        };
        Self {
            snapshot: RwLock::new(RoutingSnapshot {
                mode: settings.routing_mode,
                active_node: initial_node,
                active_base_url: initial_url,
                local_health: NodeProbe::default(),
                gcp_health: NodeProbe::default(),
                checked_at_ms: 0,
            }),
            settings: RwLock::new(settings),
        }
    }

    pub async fn get_settings(&self) -> AppSettings {
        self.settings.read().await.clone()
    }

    pub async fn update_settings(&self, next: AppSettings) {
        {
            let mut s = self.settings.write().await;
            *s = next.clone();
        }
        let mut snap = self.snapshot.write().await;
        snap.mode = next.routing_mode;
        let (node, base_url) = select_active_node(&next, &snap.local_health, &snap.gcp_health, false);
        snap.active_node = node;
        snap.active_base_url = base_url;
    }

    pub async fn current_snapshot(&self) -> RoutingSnapshot {
        self.snapshot.read().await.clone()
    }

    pub async fn resolve_target(&self) -> Result<(ActiveNode, String, RoutingMode), String> {
        let settings = self.settings.read().await.clone();
        let snap = self.snapshot.read().await.clone();
        match settings.routing_mode {
            RoutingMode::Local => Ok((ActiveNode::Local, settings.local_url, RoutingMode::Local)),
            RoutingMode::Gcp => Ok((ActiveNode::Gcp, settings.gcp_url, RoutingMode::Gcp)),
            RoutingMode::Auto => {
                if let Some(url) = snap.active_base_url {
                    if snap.active_node != ActiveNode::Offline {
                        return Ok((snap.active_node, url, RoutingMode::Auto));
                    }
                }
                if snap.checked_at_ms == 0 {
                    Ok((ActiveNode::Local, settings.local_url, RoutingMode::Auto))
                } else {
                    Err("Локальный ПК-сервер и облако GCP сейчас недоступны. Проверьте подключение.".to_string())
                }
            }
        }
    }

    pub async fn probe_all(&self, client: &Client) -> RoutingSnapshot {
        let settings = self.settings.read().await.clone();
        let (local_health, gcp_health) = tokio::join!(
            probe_healthz(client, &settings.local_url, Duration::from_millis(LOCAL_PROBE_TIMEOUT_MS)),
            probe_healthz(client, &settings.gcp_url, Duration::from_millis(GCP_PROBE_TIMEOUT_MS)),
        );
        let (active_node, active_base_url) =
            select_active_node(&settings, &local_health, &gcp_health, true);
        let next_snap = RoutingSnapshot {
            mode: settings.routing_mode,
            active_node,
            active_base_url,
            local_health,
            gcp_health,
            checked_at_ms: Utc::now().timestamp_millis(),
        };
        let mut guard = self.snapshot.write().await;
        *guard = next_snap.clone();
        next_snap
    }

    /// Fails over from Local -> Gcp when a transport error hits Auto mode.
    pub async fn failover_local_to_gcp(&self, reason: &str) -> Option<(String, RoutingSnapshot)> {
        let settings = self.settings.read().await.clone();
        if settings.routing_mode != RoutingMode::Auto {
            return None;
        }
        let mut snap = self.snapshot.write().await;
        if snap.active_node != ActiveNode::Local {
            return None;
        }
        snap.local_health = NodeProbe {
            reachable: false,
            latency_ms: None,
            status_code: None,
            error: Some(reason.to_string()),
        };
        snap.active_node = ActiveNode::Gcp;
        snap.active_base_url = Some(settings.gcp_url.clone());
        snap.checked_at_ms = Utc::now().timestamp_millis();
        Some((settings.gcp_url, snap.clone()))
    }
}

pub fn select_active_node(
    settings: &AppSettings,
    local: &NodeProbe,
    gcp: &NodeProbe,
    strict_health: bool,
) -> (ActiveNode, Option<String>) {
    match settings.routing_mode {
        RoutingMode::Auto => {
            if local.reachable {
                (ActiveNode::Local, Some(settings.local_url.clone()))
            } else if gcp.reachable || !strict_health {
                (ActiveNode::Gcp, Some(settings.gcp_url.clone()))
            } else {
                (ActiveNode::Offline, None)
            }
        }
        RoutingMode::Local => {
            if local.reachable || !strict_health {
                (ActiveNode::Local, Some(settings.local_url.clone()))
            } else {
                (ActiveNode::Offline, None)
            }
        }
        RoutingMode::Gcp => {
            if gcp.reachable || !strict_health {
                (ActiveNode::Gcp, Some(settings.gcp_url.clone()))
            } else {
                (ActiveNode::Offline, None)
            }
        }
    }
}

async fn probe_healthz(client: &Client, base_url: &str, timeout: Duration) -> NodeProbe {
    let url = format!("{}/healthz", base_url.trim_end_matches('/'));
    let started = Instant::now();
    match client.get(&url).timeout(timeout).send().await {
        Ok(resp) => {
            let status = resp.status().as_u16();
            let elapsed = started.elapsed().as_millis() as u64;
            NodeProbe {
                reachable: resp.status().is_success(),
                latency_ms: Some(elapsed),
                status_code: Some(status),
                error: if resp.status().is_success() {
                    None
                } else {
                    Some(format!("HTTP {status}"))
                },
            }
        }
        Err(err) => NodeProbe {
            reachable: false,
            latency_ms: None,
            status_code: None,
            error: Some(if err.is_timeout() {
                "Таймаут".to_string()
            } else {
                "Недоступен".to_string()
            }),
        },
    }
}

pub fn derive_ws_url(base_url: &str, path_and_query: &str) -> Result<String, String> {
    let mut parsed = Url::parse(base_url.trim())
        .map_err(|_| "Некорректный URL сервера для WebSocket.".to_string())?;
    let ws_scheme = match parsed.scheme() {
        "http" => "ws",
        "https" => "wss",
        "ws" => "ws",
        "wss" => "wss",
        _ => return Err("Неподдерживаемая схема URL для WebSocket.".to_string()),
    };
    parsed
        .set_scheme(ws_scheme)
        .map_err(|_| "Не удалось преобразовать схему URL в WebSocket.".to_string())?;
    let base_str = parsed.to_string().trim_end_matches('/').to_string();
    let suffix = if path_and_query.starts_with('/') {
        path_and_query.to_string()
    } else {
        format!("/{path_and_query}")
    };
    Ok(format!("{base_str}{suffix}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn probe(ok: bool) -> NodeProbe {
        NodeProbe {
            reachable: ok,
            latency_ms: if ok { Some(12) } else { None },
            status_code: if ok { Some(200) } else { None },
            error: None,
        }
    }

    #[test]
    fn auto_mode_prefers_local_over_gcp() {
        let settings = AppSettings::default();
        let (node, url) = select_active_node(&settings, &probe(true), &probe(true), true);
        assert_eq!(node, ActiveNode::Local);
        assert_eq!(url.as_deref(), Some("http://127.0.0.1:8000"));
    }

    #[test]
    fn auto_mode_falls_back_to_gcp_when_local_down() {
        let settings = AppSettings::default();
        let (node, url) = select_active_node(&settings, &probe(false), &probe(true), true);
        assert_eq!(node, ActiveNode::Gcp);
        assert_eq!(url.as_deref(), Some("https://api.example.com"));
    }

    #[test]
    fn auto_mode_goes_offline_when_both_down() {
        let settings = AppSettings::default();
        let (node, url) = select_active_node(&settings, &probe(false), &probe(false), true);
        assert_eq!(node, ActiveNode::Offline);
        assert!(url.is_none());
    }

    #[test]
    fn manual_mode_overrides_health() {
        let mut settings = AppSettings::default();
        settings.routing_mode = RoutingMode::Gcp;
        let (node, url) = select_active_node(&settings, &probe(true), &probe(true), true);
        assert_eq!(node, ActiveNode::Gcp);
        assert_eq!(url.as_deref(), Some("https://api.example.com"));

        settings.routing_mode = RoutingMode::Local;
        let (node2, url2) = select_active_node(&settings, &probe(false), &probe(true), true);
        assert_eq!(node2, ActiveNode::Offline);
        assert!(url2.is_none());
    }

    #[test]
    fn derive_ws_url_maps_http_and_https() {
        assert_eq!(
            derive_ws_url("http://127.0.0.1:8000/", "/ws/v1/live-voice").unwrap(),
            "ws://127.0.0.1:8000/ws/v1/live-voice"
        );
        assert_eq!(
            derive_ws_url("https://api.example.com", "/ws/v1/live-voice?locked_task_id=123").unwrap(),
            "wss://api.example.com/ws/v1/live-voice?locked_task_id=123"
        );
    }

    #[tokio::test]
    async fn failover_local_to_gcp_works_in_auto_mode() {
        let router = AdaptiveRouter::new(AppSettings::default());
        let res = router.failover_local_to_gcp("connection refused").await;
        assert!(res.is_some());
        let (url, snap) = res.unwrap();
        assert_eq!(url, "https://api.example.com");
        assert_eq!(snap.active_node, ActiveNode::Gcp);
        assert!(!snap.local_health.reachable);
    }
}
