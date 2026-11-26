use reqwest::{Client, Method, StatusCode};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::time::Duration;
use tauri::{AppHandle, Emitter};

use crate::config::{RoutingMode, TokenVault};
use crate::router::{ActiveNode, AdaptiveRouter};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ArtifactFetchResult {
    pub ready: bool,
    pub markdown: Option<String>,
    pub status: String,
    pub attempts: u32,
    pub error_code: Option<String>,
    pub message: Option<String>,
}

pub struct ApiClient {
    pub http: Client,
}

impl ApiClient {
    pub fn new() -> Result<Self, String> {
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(5))
            .build()
            .map_err(|e| format!("Не удалось создать HTTP-клиент: {e}"))?;
        Ok(Self { http })
    }

    pub async fn request_json(
        &self,
        app: Option<&AppHandle>,
        router: &AdaptiveRouter,
        vault: &TokenVault,
        method: Method,
        path_and_query: &str,
        body: Option<&Value>,
        timeout: Duration,
    ) -> Result<Value, String> {
        let token = vault.get().await.ok_or_else(|| {
            "Токен устройства не настроен. Откройте «Настройки» и сохраните device token.".to_string()
        })?;
        let (active_node, base_url, mode) = router.resolve_target().await?;
        let url = build_url(&base_url, path_and_query);

        match send_once(&self.http, &method, &url, &token, body, timeout).await {
            Ok(resp) => parse_json_response(resp).await,
            Err(err) => {
                let err_msg = classify_transport_error(&err);
                if mode == RoutingMode::Auto && active_node == ActiveNode::Local {
                    if let Some((gcp_url, snap)) = router.failover_local_to_gcp(&err_msg).await {
                        if let Some(handle) = app {
                            let _ = handle.emit("routing-status-changed", &snap);
                        }
                        if method == Method::GET {
                            let retry_url = build_url(&gcp_url, path_and_query);
                            let retry_resp = send_once(&self.http, &method, &retry_url, &token, body, timeout)
                                .await
                                .map_err(|e| format!("Ошибка сети (GCP failover): {}", classify_transport_error(&e)))?;
                            return parse_json_response(retry_resp).await;
                        }
                        return Err(format!(
                            "Локальный сервер на ПК не ответил ({err_msg}). Последующие запросы автоматически переключены на GCP; повторите действие."
                        ));
                    }
                }
                Err(format!("Ошибка сети: {err_msg}"))
            }
        }
    }

    pub async fn fetch_artifact_markdown(
        &self,
        app: Option<&AppHandle>,
        router: &AdaptiveRouter,
        vault: &TokenVault,
        task_id: &str,
    ) -> Result<ArtifactFetchResult, String> {
        let token = vault.get().await.ok_or_else(|| {
            "Токен устройства не настроен. Откройте «Настройки» и сохраните device token.".to_string()
        })?;
        let path = format!("/api/v1/tasks/{task_id}/artifact");
        let (active_node, base_url, mode) = router.resolve_target().await?;
        let url = build_url(&base_url, &path);

        let resp = match send_once(&self.http, &Method::GET, &url, &token, None, Duration::from_secs(20)).await {
            Ok(r) => r,
            Err(err) => {
                let err_msg = classify_transport_error(&err);
                if mode == RoutingMode::Auto && active_node == ActiveNode::Local {
                    if let Some((gcp_url, snap)) = router.failover_local_to_gcp(&err_msg).await {
                        if let Some(handle) = app {
                            let _ = handle.emit("routing-status-changed", &snap);
                        }
                        let retry_url = build_url(&gcp_url, &path);
                        send_once(&self.http, &Method::GET, &retry_url, &token, None, Duration::from_secs(20))
                            .await
                            .map_err(|e| format!("Ошибка сети (GCP failover): {}", classify_transport_error(&e)))?
                    } else {
                        return Err(format!("Ошибка сети: {err_msg}"));
                    }
                } else {
                    return Err(format!("Ошибка сети: {err_msg}"));
                }
            }
        };

        let status = resp.status();
        if status.is_success() {
            let markdown = resp
                .text()
                .await
                .map_err(|e| format!("Не удалось прочитать текст черновика: {e}"))?;
            return Ok(ArtifactFetchResult {
                ready: true,
                markdown: Some(markdown),
                status: "ready".to_string(),
                attempts: 0,
                error_code: None,
                message: None,
            });
        }
        if status == StatusCode::CONFLICT {
            let body: Value = resp.json().await.unwrap_or_else(|_| json!({}));
            let detail = body.get("detail").unwrap_or(&body);
            return Ok(ArtifactFetchResult {
                ready: false,
                markdown: None,
                status: detail
                    .get("status")
                    .and_then(|v| v.as_str())
                    .unwrap_or("pending")
                    .to_string(),
                attempts: detail
                    .get("attempts")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0) as u32,
                error_code: detail
                    .get("error_code")
                    .and_then(|v| v.as_str())
                    .map(|s| s.to_string()),
                message: detail
                    .get("message")
                    .and_then(|v| v.as_str())
                    .map(|s| s.to_string()),
            });
        }
        Err(format_http_error(status, resp.text().await.unwrap_or_default()))
    }
}

fn build_url(base_url: &str, path_and_query: &str) -> String {
    let base = base_url.trim_end_matches('/');
    if path_and_query.starts_with('/') {
        format!("{base}{path_and_query}")
    } else {
        format!("{base}/{path_and_query}")
    }
}

async fn send_once(
    http: &Client,
    method: &Method,
    url: &str,
    token: &str,
    body: Option<&Value>,
    timeout: Duration,
) -> Result<reqwest::Response, reqwest::Error> {
    let mut req = http
        .request(method.clone(), url)
        .bearer_auth(token)
        .timeout(timeout);
    if let Some(payload) = body {
        req = req.json(payload);
    }
    req.send().await
}

async fn parse_json_response(resp: reqwest::Response) -> Result<Value, String> {
    let status = resp.status();
    let text = resp
        .text()
        .await
        .map_err(|e| format!("Не удалось прочитать ответ сервера: {e}"))?;
    if status.is_success() {
        if text.trim().is_empty() {
            return Ok(json!({}));
        }
        return serde_json::from_str::<Value>(&text)
            .map_err(|e| format!("Сервер вернул некорректный JSON: {e}"));
    }
    Err(format_http_error(status, text))
}

fn format_http_error(status: StatusCode, raw_body: String) -> String {
    let detail = extract_detail(&raw_body);
    match status {
        StatusCode::UNAUTHORIZED => {
            "Ошибка авторизации (401): проверьте device token в Настройках.".to_string()
        }
        StatusCode::FORBIDDEN => detail.unwrap_or_else(|| "Доступ запрещён или сессия истекла (403).".to_string()),
        StatusCode::NOT_FOUND => detail.unwrap_or_else(|| "Запись или эндпоинт не найдены (404).".to_string()),
        StatusCode::CONFLICT => detail.unwrap_or_else(|| "Конфликт состояния задачи (409).".to_string()),
        StatusCode::UNPROCESSABLE_ENTITY => {
            format!("Ошибка проверки данных (422): {}", detail.unwrap_or_else(|| raw_body))
        }
        StatusCode::BAD_GATEWAY | StatusCode::SERVICE_UNAVAILABLE | StatusCode::GATEWAY_TIMEOUT => {
            detail.unwrap_or_else(|| format!("Сервер временно недоступен ({}).", status.as_u16()))
        }
        _ => detail.unwrap_or_else(|| format!("Ошибка сервера ({}).", status.as_u16())),
    }
}

fn extract_detail(raw_body: &str) -> Option<String> {
    let parsed: Value = serde_json::from_str(raw_body).ok()?;
    let detail = parsed.get("detail")?;
    if let Some(s) = detail.as_str() {
        let trimmed = s.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    if let Some(arr) = detail.as_array() {
        let msgs: Vec<String> = arr
            .iter()
            .filter_map(|item| {
                let msg = item.get("msg")?.as_str()?;
                let loc = item
                    .get("loc")
                    .and_then(|l| l.as_array())
                    .map(|parts| {
                        parts
                            .iter()
                            .filter_map(|p| p.as_str().map(str::to_string))
                            .collect::<Vec<_>>()
                            .join(".")
                    })
                    .unwrap_or_default();
                if loc.is_empty() {
                    Some(msg.to_string())
                } else {
                    Some(format!("{loc}: {msg}"))
                }
            })
            .collect();
        if !msgs.is_empty() {
            return Some(msgs.join("; "));
        }
    }
    if let Some(msg) = detail.get("message").and_then(|v| v.as_str()) {
        return Some(msg.to_string());
    }
    None
}

fn classify_transport_error(err: &reqwest::Error) -> String {
    if err.is_timeout() {
        "таймаут ожидания ответа".to_string()
    } else if err.is_connect() {
        "не удалось подключиться к серверу".to_string()
    } else {
        "обрыв сетевого соединения".to_string()
    }
}
