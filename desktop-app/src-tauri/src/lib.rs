mod api_client;
mod config;
mod live_ws;
mod notifications;
mod router;
mod screen_capture;

use api_client::{ApiClient, ArtifactFetchResult};
use config::{
    load_settings_from_path, save_settings_to_path, settings_file_path, AppSettings, TokenVault,
    FALLBACK_HOTKEY,
};
use live_ws::LiveWsManager;
use notifications::{show_toast, spawn_background_monitor};
use reqwest::Method;
use router::{AdaptiveRouter, RoutingSnapshot};
use screen_capture::{capture_screen_sync, CapturedImageResult};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt as AutostartExt};
use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};
use tokio::sync::RwLock;
use url::form_urlencoded;

pub struct AppRuntime {
    pub settings_path: PathBuf,
    pub router: AdaptiveRouter,
    pub vault: TokenVault,
    pub api: ApiClient,
    pub live: LiveWsManager,
    pub minimize_to_tray: AtomicBool,
    pub notifications_enabled: AtomicBool,
    pub active_hotkey: RwLock<String>,
}

fn focus_and_show_main(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
}

fn toggle_command_bar_window(app: &AppHandle) {
    let Some(win) = app.get_webview_window("command-bar") else {
        return;
    };
    let visible = win.is_visible().unwrap_or(false);
    if visible {
        let _ = win.hide();
    } else {
        let _ = win.center();
        let _ = win.show();
        let _ = win.set_focus();
        let _ = app.emit("command-bar-opened", ());
    }
}

fn register_shortcut_with_fallback(app: &AppHandle, requested: &str) -> Result<String, String> {
    let gs = app.global_shortcut();
    let _ = gs.unregister_all();
    let primary = requested.trim();
    if !primary.is_empty() && gs.register(primary).is_ok() {
        return Ok(primary.to_string());
    }
    if primary != FALLBACK_HOTKEY && gs.register(FALLBACK_HOTKEY).is_ok() {
        return Ok(FALLBACK_HOTKEY.to_string());
    }
    Err(format!(
        "Не удалось зарегистрировать глобальную клавишу ({primary}). Освободите комбинацию или выберите другую в Настройках."
    ))
}

#[tauri::command]
async fn get_app_settings(state: State<'_, Arc<AppRuntime>>) -> Result<AppSettings, String> {
    Ok(state.router.get_settings().await)
}

#[tauri::command]
async fn save_app_settings(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    settings: AppSettings,
) -> Result<AppSettings, String> {
    let normalized = settings.normalized()?;
    save_settings_to_path(&state.settings_path, &normalized)?;
    state
        .minimize_to_tray
        .store(normalized.minimize_to_tray, Ordering::Relaxed);
    state
        .notifications_enabled
        .store(normalized.notifications_enabled, Ordering::Relaxed);
    state.router.update_settings(normalized.clone()).await;

    let snap = state.router.probe_all(&state.api.http).await;
    let _ = app.emit("routing-status-changed", &snap);
    let _ = app.emit("ui-style-changed", &normalized.ui_style);
    Ok(normalized)
}

#[tauri::command]
async fn sync_ui_style(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    style: String,
) -> Result<AppSettings, String> {
    let mut next = state.router.get_settings().await;
    next.ui_style = style;
    let normalized = next.normalized()?;
    save_settings_to_path(&state.settings_path, &normalized)?;
    state.router.update_settings(normalized.clone()).await;
    let _ = app.emit("ui-style-changed", &normalized.ui_style);
    Ok(normalized)
}

#[tauri::command]
async fn get_registered_hotkey(state: State<'_, Arc<AppRuntime>>) -> Result<String, String> {
    Ok(state.active_hotkey.read().await.clone())
}

#[tauri::command]
async fn set_global_hotkey(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    hotkey: String,
) -> Result<String, String> {
    let actual = register_shortcut_with_fallback(&app, &hotkey)?;
    let mut settings = state.router.get_settings().await;
    settings.global_hotkey = actual.clone();
    let normalized = settings.normalized()?;
    save_settings_to_path(&state.settings_path, &normalized)?;
    state.router.update_settings(normalized).await;
    let mut hk_guard = state.active_hotkey.write().await;
    *hk_guard = actual.clone();
    Ok(actual)
}

#[tauri::command]
async fn save_device_token(
    state: State<'_, Arc<AppRuntime>>,
    token: String,
) -> Result<String, String> {
    state.vault.set(&token).await?;
    state
        .vault
        .masked()
        .await
        .ok_or_else(|| "Токен сохранён, но не прочитан.".to_string())
}

#[tauri::command]
async fn has_device_token(state: State<'_, Arc<AppRuntime>>) -> Result<bool, String> {
    Ok(state.vault.has_token().await)
}

#[tauri::command]
async fn get_masked_device_token(
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Option<String>, String> {
    Ok(state.vault.masked().await)
}

#[tauri::command]
async fn clear_device_token(state: State<'_, Arc<AppRuntime>>) -> Result<(), String> {
    state.vault.clear().await
}

#[tauri::command]
async fn probe_routing(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<RoutingSnapshot, String> {
    let snap = state.router.probe_all(&state.api.http).await;
    let _ = app.emit("routing-status-changed", &snap);
    Ok(snap)
}

#[tauri::command]
async fn get_routing_snapshot(
    state: State<'_, Arc<AppRuntime>>,
) -> Result<RoutingSnapshot, String> {
    Ok(state.router.current_snapshot().await)
}

#[tauri::command]
async fn get_system_status(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/system/status",
            None,
            Duration::from_secs(12),
        )
        .await
}

#[tauri::command]
async fn get_briefing(app: AppHandle, state: State<'_, Arc<AppRuntime>>) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/schedule/briefing",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn get_today_tasks(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/tasks/today",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn get_tasks_overview(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    days_back: Option<u32>,
    days_ahead: Option<u32>,
) -> Result<Value, String> {
    let back = days_back.unwrap_or(7).clamp(1, 30);
    let ahead = days_ahead.unwrap_or(7).clamp(1, 14);
    let path = format!("/api/v1/tasks/overview?days_back={back}&days_ahead={ahead}");
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            &path,
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn get_schedule_plan(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    title: Option<String>,
    category: Option<String>,
    preferred_start_iso: Option<String>,
    duration_min: Option<u32>,
) -> Result<Value, String> {
    let path = {
        let mut ser = form_urlencoded::Serializer::new(String::new());
        if let Some(t) = title.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            ser.append_pair("title", t);
        }
        if let Some(c) = category.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            ser.append_pair("category", c);
        }
        if let Some(p) = preferred_start_iso
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            ser.append_pair("preferred_start_iso", p);
        }
        if let Some(d) = duration_min {
            ser.append_pair("duration_min", &d.clamp(5, 240).to_string());
        }
        let q = ser.finish();
        if q.is_empty() {
            "/api/v1/schedule/plan".to_string()
        } else {
            format!("/api/v1/schedule/plan?{q}")
        }
    };
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            &path,
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn get_schedule_anchors(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/schedule/anchors",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn seed_default_anchors(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            "/api/v1/schedule/anchors/seed-default",
            None,
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn start_task(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    check_in_after_min: Option<u32>,
) -> Result<Value, String> {
    let body = match check_in_after_min {
        Some(m) => json!({ "check_in_after_min": m.clamp(5, 180) }),
        None => json!({}),
    };
    let path = format!("/api/v1/tasks/{task_id}/start");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn complete_task(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    actual_duration_min: Option<u32>,
    completion_note: Option<String>,
) -> Result<Value, String> {
    let mut obj = serde_json::Map::new();
    if let Some(d) = actual_duration_min {
        obj.insert("actual_duration_min".to_string(), json!(d.clamp(1, 480)));
    }
    if let Some(note) = completion_note
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        obj.insert("completion_note".to_string(), json!(note));
    }
    let body = Value::Object(obj);
    let path = format!("/api/v1/tasks/{task_id}/complete");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn snooze_task(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    minutes: Option<u32>,
    reason: Option<String>,
) -> Result<Value, String> {
    let mut obj = serde_json::Map::new();
    obj.insert("minutes".to_string(), json!(minutes.unwrap_or(15).clamp(1, 240)));
    if let Some(r) = reason.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        obj.insert("reason".to_string(), json!(r));
    }
    let body = Value::Object(obj);
    let path = format!("/api/v1/tasks/{task_id}/snooze");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn cancel_task(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    reason: Option<String>,
) -> Result<Value, String> {
    let body = match reason.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(r) => json!({ "reason": r }),
        None => json!({}),
    };
    let path = format!("/api/v1/tasks/{task_id}/cancel");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn update_task(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    patch: Value,
) -> Result<Value, String> {
    let path = format!("/api/v1/tasks/{task_id}");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::PATCH,
            &path,
            Some(&patch),
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn stop_timer(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
    reason: Option<String>,
) -> Result<Value, String> {
    let r = match reason.as_deref() {
        Some("elapsed") => "elapsed",
        _ => "cancelled",
    };
    let body = json!({ "reason": r });
    let path = format!("/api/v1/timers/{task_id}/stop");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(15),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn send_voice_turn(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    payload: Value,
) -> Result<Value, String> {
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            "/api/v1/orchestrator/voice-turn",
            Some(&payload),
            Duration::from_secs(60),
        )
        .await?;
    if res
        .get("executed_actions")
        .and_then(|v| v.as_array())
        .is_some_and(|arr| !arr.is_empty())
    {
        let _ = app.emit("tasks-updated", ());
    }
    Ok(res)
}

#[tauri::command]
async fn ask_question(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    payload: Value,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            "/api/v1/assistant/question",
            Some(&payload),
            Duration::from_secs(45),
        )
        .await
}

#[tauri::command]
async fn get_persona(app: AppHandle, state: State<'_, Arc<AppRuntime>>) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/persona",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn update_persona(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    persona: Value,
) -> Result<Value, String> {
    let body = json!({ "persona": persona });
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::PUT,
            "/api/v1/persona",
            Some(&body),
            Duration::from_secs(20),
        )
        .await
}

#[tauri::command]
async fn list_study_materials(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/study-materials",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn upsert_study_material(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    payload: Value,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            "/api/v1/study-materials",
            Some(&payload),
            Duration::from_secs(25),
        )
        .await
}

#[tauri::command]
async fn get_task_artifact(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
) -> Result<ArtifactFetchResult, String> {
    state
        .api
        .fetch_artifact_markdown(Some(&app), &state.router, &state.vault, &task_id)
        .await
}

#[tauri::command]
async fn review_task_artifact(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
) -> Result<Value, String> {
    let path = format!("/api/v1/tasks/{task_id}/artifact/review");
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            None,
            Duration::from_secs(20),
        )
        .await?;
    let _ = app.emit("tasks-updated", ());
    Ok(res)
}

#[tauri::command]
async fn get_active_study_session(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
) -> Result<Value, String> {
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            "/api/v1/subagent/study-session",
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn get_study_session(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    task_id: String,
) -> Result<Value, String> {
    let path = format!("/api/v1/subagent/study-session/{task_id}");
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::GET,
            &path,
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn send_study_turn(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    payload: Value,
) -> Result<Value, String> {
    let res = state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            "/api/v1/subagent/study-turn",
            Some(&payload),
            Duration::from_secs(60),
        )
        .await?;
    if res.get("is_completed").and_then(|v| v.as_bool()) == Some(true) {
        let _ = app.emit("tasks-updated", ());
    }
    Ok(res)
}

#[tauri::command]
async fn capture_screen(
    app: AppHandle,
    mode: String,
    hide_command_bar_during_capture: Option<bool>,
) -> Result<CapturedImageResult, String> {
    let should_hide_bar = hide_command_bar_during_capture.unwrap_or(false);
    let was_bar_visible = if should_hide_bar {
        if let Some(bar) = app.get_webview_window("command-bar") {
            let vis = bar.is_visible().unwrap_or(false);
            if vis {
                let _ = bar.hide();
                tokio::time::sleep(Duration::from_millis(140)).await;
            }
            vis
        } else {
            false
        }
    } else {
        false
    };

    let capture_res = tauri::async_runtime::spawn_blocking(move || capture_screen_sync(&mode))
        .await
        .map_err(|e| format!("Ошибка потока захвата экрана: {e}"))?;

    if was_bar_visible {
        if let Some(bar) = app.get_webview_window("command-bar") {
            let _ = bar.show();
            let _ = bar.set_focus();
        }
    }
    capture_res
}

#[tauri::command]
async fn live_connect(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    locked_task_id: Option<String>,
) -> Result<(), String> {
    state
        .live
        .connect(app, &state.router, &state.vault, locked_task_id)
        .await
}

#[tauri::command]
async fn live_send_pcm_base64(
    state: State<'_, Arc<AppRuntime>>,
    pcm_b64: String,
) -> Result<(), String> {
    state.live.send_pcm_base64(&pcm_b64).await
}

#[tauri::command]
async fn live_send_control(
    state: State<'_, Arc<AppRuntime>>,
    payload: Value,
) -> Result<(), String> {
    state.live.send_control(payload).await
}

#[tauri::command]
async fn live_attach_image(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    session_id: String,
    image_base64: String,
    image_mime_type: String,
) -> Result<Value, String> {
    let path = format!("/api/v1/live-voice/{session_id}/image");
    let body = json!({
        "image_base64": image_base64,
        "image_mime_type": image_mime_type,
    });
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::POST,
            &path,
            Some(&body),
            Duration::from_secs(20),
        )
        .await
}

#[tauri::command]
async fn live_clear_image(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    session_id: String,
) -> Result<Value, String> {
    let path = format!("/api/v1/live-voice/{session_id}/image");
    state
        .api
        .request_json(
            Some(&app),
            &state.router,
            &state.vault,
            Method::DELETE,
            &path,
            None,
            Duration::from_secs(15),
        )
        .await
}

#[tauri::command]
async fn live_disconnect(app: AppHandle, state: State<'_, Arc<AppRuntime>>) -> Result<(), String> {
    state.live.disconnect(&app).await;
    Ok(())
}

#[tauri::command]
async fn toggle_command_bar(app: AppHandle) -> Result<(), String> {
    toggle_command_bar_window(&app);
    Ok(())
}

#[tauri::command]
async fn hide_command_bar(app: AppHandle) -> Result<(), String> {
    if let Some(win) = app.get_webview_window("command-bar") {
        let _ = win.hide();
    }
    Ok(())
}

#[tauri::command]
async fn show_main_window(app: AppHandle) -> Result<(), String> {
    focus_and_show_main(&app);
    Ok(())
}

#[tauri::command]
async fn show_focus_pill(app: AppHandle) -> Result<(), String> {
    if let Some(win) = app.get_webview_window("focus-pill") {
        let _ = win.show();
    }
    Ok(())
}

#[tauri::command]
async fn hide_focus_pill(app: AppHandle) -> Result<(), String> {
    if let Some(win) = app.get_webview_window("focus-pill") {
        let _ = win.hide();
    }
    Ok(())
}

#[tauri::command]
async fn toggle_focus_pill(app: AppHandle) -> Result<bool, String> {
    let Some(win) = app.get_webview_window("focus-pill") else {
        return Ok(false);
    };
    let visible = win.is_visible().unwrap_or(false);
    if visible {
        let _ = win.hide();
        Ok(false)
    } else {
        let _ = win.show();
        Ok(true)
    }
}

#[tauri::command]
async fn notify_tasks_changed(app: AppHandle) -> Result<(), String> {
    let _ = app.emit("tasks-updated", ());
    Ok(())
}

#[tauri::command]
async fn send_desktop_notification(
    app: AppHandle,
    title: String,
    body: String,
) -> Result<(), String> {
    show_toast(&app, &title, &body)
}

#[tauri::command]
async fn set_autostart_enabled(
    app: AppHandle,
    state: State<'_, Arc<AppRuntime>>,
    enabled: bool,
) -> Result<bool, String> {
    let mgr = app.autolaunch();
    if enabled {
        mgr.enable()
            .map_err(|e| format!("Не удалось включить автозапуск Windows: {e}"))?;
    } else {
        mgr.disable()
            .map_err(|e| format!("Не удалось отключить автозапуск Windows: {e}"))?;
    }
    let actual = mgr.is_enabled().unwrap_or(enabled);
    let mut settings = state.router.get_settings().await;
    settings.autostart_enabled = actual;
    if let Ok(normalized) = settings.normalized() {
        let _ = save_settings_to_path(&state.settings_path, &normalized);
        state.router.update_settings(normalized).await;
    }
    Ok(actual)
}

#[tauri::command]
async fn is_autostart_enabled(app: AppHandle) -> Result<bool, String> {
    Ok(app.autolaunch().is_enabled().unwrap_or(false))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(
            tauri_plugin_global_shortcut::Builder::new()
                .with_handler(|app, _shortcut, event| {
                    if event.state() == ShortcutState::Pressed {
                        toggle_command_bar_window(app);
                    }
                })
                .build(),
        )
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_autostart::init(
            MacosLauncher::LaunchAgent,
            None,
        ))
        .setup(|app| {
            let config_dir = app
                .path()
                .app_config_dir()
                .unwrap_or_else(|_| std::env::temp_dir().join("assistant-secretary-desktop"));
            let settings_path = settings_file_path(&config_dir);
            let settings = load_settings_from_path(&settings_path);
            let initial_hotkey = settings.global_hotkey.clone();
            let minimize_to_tray = settings.minimize_to_tray;
            let notifications_enabled = settings.notifications_enabled;

            let api = ApiClient::new().map_err(|e| std::io::Error::other(e))?;
            let runtime = Arc::new(AppRuntime {
                settings_path,
                router: AdaptiveRouter::new(settings),
                vault: TokenVault::load_initial(),
                api,
                live: LiveWsManager::new(),
                minimize_to_tray: AtomicBool::new(minimize_to_tray),
                notifications_enabled: AtomicBool::new(notifications_enabled),
                active_hotkey: RwLock::new(initial_hotkey.clone()),
            });

            app.manage(runtime.clone());

            let handle = app.handle().clone();
            if let Ok(actual) = register_shortcut_with_fallback(&handle, &initial_hotkey) {
                let rt_hk = runtime.clone();
                tauri::async_runtime::spawn(async move {
                    let mut guard = rt_hk.active_hotkey.write().await;
                    *guard = actual;
                });
            }

            // Build Windows tray icon + menu
            let open_main =
                MenuItem::with_id(app, "open_main", "Открыть Секретарь", true, None::<&str>)?;
            let open_cmd = MenuItem::with_id(
                app,
                "open_cmd",
                "Командная строка",
                true,
                None::<&str>,
            )?;
            let toggle_pill =
                MenuItem::with_id(app, "toggle_pill", "Капсула фокуса", true, None::<&str>)?;
            let probe_srv =
                MenuItem::with_id(app, "probe_srv", "Проверить сервер", true, None::<&str>)?;
            let sep = PredefinedMenuItem::separator(app)?;
            let quit_app = MenuItem::with_id(app, "quit_app", "Выход", true, None::<&str>)?;

            let tray_menu = Menu::with_items(
                app,
                &[&open_main, &open_cmd, &toggle_pill, &probe_srv, &sep, &quit_app],
            )?;

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&tray_menu)
                .tooltip("Секретарь")
                .on_menu_event(|app_handle, event| match event.id.as_ref() {
                    "open_main" => focus_and_show_main(app_handle),
                    "open_cmd" => toggle_command_bar_window(app_handle),
                    "toggle_pill" => {
                        if let Some(win) = app_handle.get_webview_window("focus-pill") {
                            if win.is_visible().unwrap_or(false) {
                                let _ = win.hide();
                            } else {
                                let _ = win.show();
                            }
                        }
                    }
                    "probe_srv" => {
                        let ah = app_handle.clone();
                        tauri::async_runtime::spawn(async move {
                            let rt = ah.state::<Arc<AppRuntime>>();
                            let snap = rt.router.probe_all(&rt.api.http).await;
                            let _ = ah.emit("routing-status-changed", &snap);
                        });
                    }
                    "quit_app" => {
                        app_handle.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        focus_and_show_main(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon().cloned() {
                tray_builder = tray_builder.icon(icon);
            }
            let _tray = tray_builder.build(app)?;

            spawn_background_monitor(handle, runtime);
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() == "main" {
                if let WindowEvent::CloseRequested { api, .. } = event {
                    let rt = window.state::<Arc<AppRuntime>>();
                    if rt.minimize_to_tray.load(Ordering::Relaxed) {
                        api.prevent_close();
                        let _ = window.hide();
                    }
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_app_settings,
            save_app_settings,
            sync_ui_style,
            get_registered_hotkey,
            set_global_hotkey,
            save_device_token,
            has_device_token,
            get_masked_device_token,
            clear_device_token,
            probe_routing,
            get_routing_snapshot,
            get_system_status,
            get_briefing,
            get_today_tasks,
            get_tasks_overview,
            get_schedule_plan,
            get_schedule_anchors,
            seed_default_anchors,
            start_task,
            complete_task,
            snooze_task,
            cancel_task,
            update_task,
            stop_timer,
            send_voice_turn,
            ask_question,
            get_persona,
            update_persona,
            list_study_materials,
            upsert_study_material,
            get_task_artifact,
            review_task_artifact,
            get_active_study_session,
            get_study_session,
            send_study_turn,
            capture_screen,
            live_connect,
            live_send_pcm_base64,
            live_send_control,
            live_attach_image,
            live_clear_image,
            live_disconnect,
            toggle_command_bar,
            hide_command_bar,
            show_main_window,
            show_focus_pill,
            hide_focus_pill,
            toggle_focus_pill,
            notify_tasks_changed,
            send_desktop_notification,
            set_autostart_enabled,
            is_autostart_enabled,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Secretary Desktop");
}
