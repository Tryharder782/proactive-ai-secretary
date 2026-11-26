use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use futures_util::{SinkExt, StreamExt};
use serde::Serialize;
use serde_json::{json, Value};
use tokio::sync::{mpsc, Mutex};
use tokio::task::JoinHandle;
use tokio_tungstenite::connect_async;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::Message;
use url::form_urlencoded;

use tauri::{AppHandle, Emitter};

use crate::config::TokenVault;
use crate::router::{derive_ws_url, AdaptiveRouter};

#[derive(Debug, Clone, Serialize)]
pub struct LiveStatusEvent {
    pub state: String,
    pub message: Option<String>,
    pub endpoint: Option<String>,
}

enum OutgoingFrame {
    Binary(Vec<u8>),
    Text(String),
    Close,
}

struct LiveHandle {
    tx: mpsc::Sender<OutgoingFrame>,
    task: JoinHandle<()>,
}

pub struct LiveWsManager {
    active: Mutex<Option<LiveHandle>>,
}

impl LiveWsManager {
    pub fn new() -> Self {
        Self {
            active: Mutex::new(None),
        }
    }

    pub async fn connect(
        &self,
        app: AppHandle,
        router: &AdaptiveRouter,
        vault: &TokenVault,
        locked_task_id: Option<String>,
    ) -> Result<(), String> {
        self.disconnect(&app).await;

        let token = vault.get().await.ok_or_else(|| {
            "Токен устройства не настроен. Сохраните токен в Настройках перед запуском голоса.".to_string()
        })?;
        let (_node, base_url, _mode) = router.resolve_target().await?;

        let path_and_query = match locked_task_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            Some(id) => {
                let encoded: String = form_urlencoded::Serializer::new(String::new())
                    .append_pair("locked_task_id", id)
                    .finish();
                format!("/ws/v1/live-voice?{encoded}")
            }
            None => "/ws/v1/live-voice".to_string(),
        };
        let ws_url = derive_ws_url(&base_url, &path_and_query)?;

        let mut req = ws_url
            .clone()
            .into_client_request()
            .map_err(|e| format!("Некорректный WebSocket URL: {e}"))?;
        req.headers_mut().insert(
            "Authorization",
            format!("Bearer {token}")
                .parse()
                .map_err(|_| "Токен содержит недопустимые символы для HTTP-заголовка.".to_string())?,
        );

        let _ = app.emit(
            "live-status",
            LiveStatusEvent {
                state: "connecting".to_string(),
                message: None,
                endpoint: Some(ws_url.clone()),
            },
        );

        let (ws_stream, _) = connect_async(req).await.map_err(|e| {
            let msg = format!("Не удалось открыть Live Voice соединение: {e}");
            let _ = app.emit(
                "live-status",
                LiveStatusEvent {
                    state: "error".to_string(),
                    message: Some(msg.clone()),
                    endpoint: Some(ws_url.clone()),
                },
            );
            msg
        })?;

        let (mut write, mut read) = ws_stream.split();
        let (tx, mut rx) = mpsc::channel::<OutgoingFrame>(256);

        let _ = app.emit(
            "live-status",
            LiveStatusEvent {
                state: "connected".to_string(),
                message: None,
                endpoint: Some(ws_url),
            },
        );

        let app_for_task = app.clone();
        let task = tokio::spawn(async move {
            let writer = async {
                while let Some(frame) = rx.recv().await {
                    match frame {
                        OutgoingFrame::Binary(bytes) => {
                            if write.send(Message::Binary(bytes.into())).await.is_err() {
                                break;
                            }
                        }
                        OutgoingFrame::Text(txt) => {
                            if write.send(Message::Text(txt.into())).await.is_err() {
                                break;
                            }
                        }
                        OutgoingFrame::Close => {
                            let _ = write.send(Message::Text(r#"{"type":"session_end"}"#.into())).await;
                            let _ = write.close().await;
                            break;
                        }
                    }
                }
            };

            let reader = async {
                while let Some(item) = read.next().await {
                    match item {
                        Ok(Message::Binary(bytes)) => {
                            let encoded = B64.encode(&bytes);
                            let _ = app_for_task.emit("live-audio", encoded);
                        }
                        Ok(Message::Text(txt)) => {
                            if let Ok(parsed) = serde_json::from_str::<Value>(&txt) {
                                let _ = app_for_task.emit("live-json", parsed);
                            }
                        }
                        Ok(Message::Close(_)) => {
                            break;
                        }
                        Ok(Message::Ping(_)) | Ok(Message::Pong(_)) | Ok(Message::Frame(_)) => {}
                        Err(err) => {
                            let _ = app_for_task.emit(
                                "live-json",
                                json!({
                                    "type": "error",
                                    "code": "ws_read_error",
                                    "message": format!("Соединение Live Voice прервано: {err}")
                                }),
                            );
                            break;
                        }
                    }
                }
            };

            tokio::select! {
                _ = writer => {}
                _ = reader => {}
            }

            let _ = app_for_task.emit(
                "live-status",
                LiveStatusEvent {
                    state: "disconnected".to_string(),
                    message: None,
                    endpoint: None,
                },
            );
        });

        let mut guard = self.active.lock().await;
        *guard = Some(LiveHandle { tx, task });
        Ok(())
    }

    pub async fn send_pcm_base64(&self, pcm_b64: &str) -> Result<(), String> {
        let bytes = B64
            .decode(pcm_b64.trim())
            .map_err(|e| format!("Некорректный PCM base64: {e}"))?;
        if bytes.is_empty() {
            return Ok(());
        }
        let tx = {
            let guard = self.active.lock().await;
            guard.as_ref().map(|h| h.tx.clone())
        };
        let Some(sender) = tx else {
            return Err("Live-сессия не подключена.".to_string());
        };
        sender
            .send(OutgoingFrame::Binary(bytes))
            .await
            .map_err(|_| "Канал Live Voice уже закрыт.".to_string())
    }

    pub async fn send_control(&self, payload: Value) -> Result<(), String> {
        let txt = serde_json::to_string(&payload)
            .map_err(|e| format!("Ошибка сериализации команды Live: {e}"))?;
        let tx = {
            let guard = self.active.lock().await;
            guard.as_ref().map(|h| h.tx.clone())
        };
        let Some(sender) = tx else {
            return Err("Live-сессия не подключена.".to_string());
        };
        sender
            .send(OutgoingFrame::Text(txt))
            .await
            .map_err(|_| "Канал Live Voice уже закрыт.".to_string())
    }

    pub async fn disconnect(&self, app: &AppHandle) {
        let prev = {
            let mut guard = self.active.lock().await;
            guard.take()
        };
        if let Some(handle) = prev {
            let _ = handle.tx.send(OutgoingFrame::Close).await;
            tokio::time::sleep(std::time::Duration::from_millis(80)).await;
            handle.task.abort();
            let _ = app.emit(
                "live-status",
                LiveStatusEvent {
                    state: "disconnected".to_string(),
                    message: None,
                    endpoint: None,
                },
            );
        }
    }
}
