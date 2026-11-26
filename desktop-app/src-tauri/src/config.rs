use keyring::Entry;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use tokio::sync::RwLock;
use url::Url;

pub const DEFAULT_LOCAL_URL: &str = "http://127.0.0.1:8000";
pub const DEFAULT_GCP_URL: &str = "https://api.example.com";
pub const DEFAULT_HOTKEY: &str = "Alt+Space";
pub const FALLBACK_HOTKEY: &str = "Ctrl+Shift+Space";
const KEYRING_SERVICE: &str = "ai.lifemanager.secretary.desktop";
const KEYRING_ACCOUNT: &str = "device_api_token";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RoutingMode {
    Auto,
    Local,
    Gcp,
}

impl Default for RoutingMode {
    fn default() -> Self {
        Self::Auto
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct AppSettings {
    pub routing_mode: RoutingMode,
    pub local_url: String,
    pub gcp_url: String,
    pub ui_style: String,
    pub global_hotkey: String,
    pub minimize_to_tray: bool,
    pub notifications_enabled: bool,
    pub focus_pill_auto: bool,
    pub autostart_enabled: bool,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            routing_mode: RoutingMode::Auto,
            local_url: DEFAULT_LOCAL_URL.to_string(),
            gcp_url: DEFAULT_GCP_URL.to_string(),
            ui_style: "obsidian".to_string(),
            global_hotkey: DEFAULT_HOTKEY.to_string(),
            minimize_to_tray: true,
            notifications_enabled: true,
            focus_pill_auto: true,
            autostart_enabled: false,
        }
    }
}

impl AppSettings {
    pub fn normalized(mut self) -> Result<Self, String> {
        self.local_url = normalize_base_url(&self.local_url)?;
        self.gcp_url = normalize_base_url(&self.gcp_url)?;
        let style = self.ui_style.trim().to_lowercase();
        self.ui_style = match style.as_str() {
            "obsidian" | "focus" | "paper" => style,
            _ => "obsidian".to_string(),
        };
        let hk = self.global_hotkey.trim();
        self.global_hotkey = if hk.is_empty() {
            DEFAULT_HOTKEY.to_string()
        } else {
            hk.to_string()
        };
        Ok(self)
    }
}

/// Validates and canonicalizes a backend base URL (http/https only, no credentials/query/fragment).
pub fn normalize_base_url(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("URL сервера не может быть пустым.".to_string());
    }
    let parsed = Url::parse(trimmed)
        .map_err(|_| "Некорректный формат URL. Укажите адрес с http:// или https://.".to_string())?;
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return Err("Допускаются только схемы http:// или https://.".to_string());
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err("URL не должен содержать логин или пароль.".to_string());
    }
    if parsed.query().is_some() || parsed.fragment().is_some() {
        return Err("URL базы не должен содержать параметры запроса (?) или фрагмент (#).".to_string());
    }
    if parsed.host_str().is_none() {
        return Err("В URL отсутствует имя хоста.".to_string());
    }
    let mut normalized = parsed.to_string();
    while normalized.ends_with('/') {
        normalized.pop();
    }
    Ok(normalized)
}

pub fn load_settings_from_path(path: &Path) -> AppSettings {
    match fs::read_to_string(path) {
        Ok(content) => serde_json::from_str::<AppSettings>(&content)
            .ok()
            .and_then(|s| s.normalized().ok())
            .unwrap_or_default(),
        Err(_) => AppSettings::default(),
    }
}

pub fn save_settings_to_path(path: &Path, settings: &AppSettings) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("Не удалось создать папку настроек: {e}"))?;
    }
    let json = serde_json::to_string_pretty(settings)
        .map_err(|e| format!("Ошибка сериализации настроек: {e}"))?;
    let tmp_path = path.with_extension("json.tmp");
    fs::write(&tmp_path, json.as_bytes())
        .map_err(|e| format!("Не удалось записать временный файл настроек: {e}"))?;
    if path.exists() {
        let _ = fs::remove_file(path);
    }
    fs::rename(&tmp_path, path)
        .map_err(|e| format!("Не удалось сохранить файл настроек: {e}"))?;
    Ok(())
}

pub struct TokenVault {
    cached: RwLock<Option<String>>,
}

impl TokenVault {
    pub fn load_initial() -> Self {
        let initial = read_keyring_token();
        Self {
            cached: RwLock::new(initial),
        }
    }

    pub async fn get(&self) -> Option<String> {
        let guard = self.cached.read().await;
        if let Some(tok) = guard.as_ref() {
            return Some(tok.clone());
        }
        drop(guard);
        let from_kr = read_keyring_token();
        if let Some(ref tok) = from_kr {
            let mut w = self.cached.write().await;
            *w = Some(tok.clone());
        }
        from_kr
    }

    pub async fn set(&self, raw_token: &str) -> Result<(), String> {
        let cleaned = raw_token.trim();
        if cleaned.is_empty() {
            return Err("Токен устройства не может быть пустым.".to_string());
        }
        let entry = Entry::new(KEYRING_SERVICE, KEYRING_ACCOUNT)
            .map_err(|e| format!("Хранилище Windows недоступно: {e}"))?;
        entry
            .set_password(cleaned)
            .map_err(|e| format!("Не удалось сохранить токен в Windows Credential Manager: {e}"))?;
        let mut guard = self.cached.write().await;
        *guard = Some(cleaned.to_string());
        Ok(())
    }

    pub async fn clear(&self) -> Result<(), String> {
        if let Ok(entry) = Entry::new(KEYRING_SERVICE, KEYRING_ACCOUNT) {
            let _ = entry.delete_credential();
        }
        let mut guard = self.cached.write().await;
        *guard = None;
        Ok(())
    }

    pub async fn has_token(&self) -> bool {
        self.get().await.is_some()
    }

    pub async fn masked(&self) -> Option<String> {
        self.get().await.map(|t| mask_token(&t))
    }
}

fn read_keyring_token() -> Option<String> {
    let entry = Entry::new(KEYRING_SERVICE, KEYRING_ACCOUNT).ok()?;
    match entry.get_password() {
        Ok(val) => {
            let trimmed = val.trim().to_string();
            if trimmed.is_empty() {
                None
            } else {
                Some(trimmed)
            }
        }
        Err(_) => None,
    }
}

pub fn mask_token(token: &str) -> String {
    let chars: Vec<char> = token.chars().collect();
    if chars.len() <= 8 {
        return "••••••••".to_string();
    }
    let head: String = chars.iter().take(4).collect();
    let tail: String = chars.iter().skip(chars.len() - 4).collect();
    format!("{head}••••{tail}")
}

pub fn settings_file_path(config_dir: &Path) -> PathBuf {
    config_dir.join("settings.json")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_base_url_strips_trailing_slash_and_keeps_prefix() {
        assert_eq!(
            normalize_base_url("https://api.example.com/").unwrap(),
            "https://api.example.com"
        );
        assert_eq!(
            normalize_base_url("http://127.0.0.1:8000/api-proxy///").unwrap(),
            "http://127.0.0.1:8000/api-proxy"
        );
    }

    #[test]
    fn normalize_base_url_rejects_bad_inputs() {
        assert!(normalize_base_url("").is_err());
        assert!(normalize_base_url("ftp://example.com").is_err());
        assert!(normalize_base_url("https://user:pass@example.com").is_err());
        assert!(normalize_base_url("https://example.com?foo=bar").is_err());
        assert!(normalize_base_url("https://example.com#frag").is_err());
    }

    #[test]
    fn settings_roundtrip_preserves_fields() {
        let dir = std::env::temp_dir().join("assistant_secretary_settings_test");
        let path = dir.join("settings.json");
        let original = AppSettings {
            routing_mode: RoutingMode::Local,
            local_url: "http://127.0.0.1:8000/".to_string(),
            gcp_url: "https://api.example.com/".to_string(),
            ui_style: "FOCUS".to_string(),
            global_hotkey: "Ctrl+Shift+Space".to_string(),
            minimize_to_tray: false,
            notifications_enabled: true,
            focus_pill_auto: false,
            autostart_enabled: true,
        }
        .normalized()
        .unwrap();

        save_settings_to_path(&path, &original).unwrap();
        let loaded = load_settings_from_path(&path);
        assert_eq!(loaded, original);
        assert_eq!(loaded.ui_style, "focus");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn mask_token_hides_middle() {
        assert_eq!(mask_token("short"), "••••••••");
        assert_eq!(mask_token("abcd12345678wxyz"), "abcd••••wxyz");
    }
}
