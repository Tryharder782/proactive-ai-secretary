use chrono::{DateTime, Utc};
use serde_json::Value;
use std::collections::HashSet;
use std::sync::atomic::Ordering;
use std::time::Duration;
use tauri::{AppHandle, Emitter};
use tauri_plugin_notification::NotificationExt;
use tokio::sync::Mutex;

use crate::AppRuntime;

pub fn show_toast(app: &AppHandle, title: &str, body: &str) -> Result<(), String> {
    app.notification()
        .builder()
        .title(title)
        .body(body)
        .show()
        .map_err(|e| format!("Не удалось показать Windows-уведомление: {e}"))
}

pub fn spawn_background_monitor(app: AppHandle, runtime: std::sync::Arc<AppRuntime>) {
    let notified: Mutex<HashSet<String>> = Mutex::new(HashSet::new());

    tauri::async_runtime::spawn(async move {
        // Initial probe immediately on startup
        let initial_snap = runtime.router.probe_all(&runtime.api.http).await;
        let _ = app.emit("routing-status-changed", &initial_snap);

        let mut interval = tokio::time::interval(Duration::from_secs(30));
        // Skip first immediate tick since we just probed above
        interval.tick().await;

        loop {
            interval.tick().await;
            let snap = runtime.router.probe_all(&runtime.api.http).await;
            let _ = app.emit("routing-status-changed", &snap);

            if !runtime.notifications_enabled.load(Ordering::Relaxed) {
                continue;
            }
            if !runtime.vault.has_token().await {
                continue;
            }

            if let Ok(today) = runtime
                .api
                .request_json(
                    Some(&app),
                    &runtime.router,
                    &runtime.vault,
                    reqwest::Method::GET,
                    "/api/v1/tasks/today",
                    None,
                    Duration::from_secs(10),
                )
                .await
            {
                check_due_tasks(&app, &today, &notified).await;
                let _ = app.emit("tasks-background-tick", &today);
            }
        }
    });
}

async fn check_due_tasks(app: &AppHandle, payload: &Value, notified: &Mutex<HashSet<String>>) {
    let Some(tasks) = payload.get("tasks").and_then(|v| v.as_array()) else {
        return;
    };
    let now = Utc::now();
    let mut seen = notified.lock().await;
    if seen.len() > 500 {
        seen.clear();
    }

    for task in tasks {
        let Some(id) = task.get("id").and_then(|v| v.as_str()) else {
            continue;
        };
        let status = task.get("status").and_then(|v| v.as_str()).unwrap_or("");
        if !matches!(status, "pending" | "snoozed" | "in_progress" | "delegated") {
            continue;
        }
        let title = task
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("Задача");
        let trigger_iso = if status == "in_progress" {
            task.get("check_in_at_local_iso")
                .and_then(|v| v.as_str())
                .or_else(|| task.get("scheduled_at_local_iso").and_then(|v| v.as_str()))
        } else {
            task.get("scheduled_at_local_iso").and_then(|v| v.as_str())
        };
        let Some(trigger_str) = trigger_iso else {
            continue;
        };
        let Ok(parsed) = DateTime::parse_from_rfc3339(trigger_str) else {
            continue;
        };
        let delta_sec = now.signed_duration_since(parsed.with_timezone(&Utc)).num_seconds();
        if (0..=120).contains(&delta_sec) {
            let dedupe_key = format!("{id}:{status}:{trigger_str}");
            if seen.insert(dedupe_key) {
                let heading = if status == "in_progress" {
                    "Проверка выполнения"
                } else {
                    "Напоминание от Секретаря"
                };
                let body = if status == "in_progress" {
                    format!("Как дела с задачей «{title}»? Открой Секретаря или нажми Готово.")
                } else {
                    format!("Пора приступить: {title}")
                };
                let _ = show_toast(app, heading, &body);
                let _ = app.emit("task-reminder-due", task);
            }
        }
    }
}
