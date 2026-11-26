import {
  Bell,
  CheckCircle2,
  KeyRound,
  Keyboard,
  Palette,
  RefreshCw,
  Server,
  ShieldCheck,
  Trash2,
} from "lucide-react";
import { useEffect, useState } from "react";
import { describeRoutingMode, formatFailoverHint } from "../lib/adaptiveRouter";
import { tauriApi } from "../lib/tauriBridge";
import { ASSISTANT_THEMES, type AppUiStyle } from "../styles/themes";
import type {
  AppSettings,
  RoutingMode,
  RoutingSnapshot,
  SystemStatusResponse,
} from "../types/api";

interface SettingsPageProps {
  settings: AppSettings;
  routing: RoutingSnapshot | null;
  hasToken: boolean;
  maskedToken: string | null;
  uiStyle: AppUiStyle;
  onSettingsChanged: (next: AppSettings) => void;
  onRoutingUpdated: (snap: RoutingSnapshot) => void;
  onTokenStateChanged: (has: boolean, masked: string | null) => void;
  onUiStyleChanged: (style: AppUiStyle) => void;
}

const HOTKEY_PRESETS = ["Alt+Space", "Ctrl+Shift+Space", "Alt+Shift+Space"];

export function SettingsPage({
  settings,
  routing,
  hasToken,
  maskedToken,
  uiStyle,
  onSettingsChanged,
  onRoutingUpdated,
  onTokenStateChanged,
  onUiStyleChanged,
}: SettingsPageProps) {
  const [draft, setDraft] = useState<AppSettings>(settings);
  const [tokenInput, setTokenInput] = useState("");
  const [registeredHotkey, setRegisteredHotkey] = useState(settings.global_hotkey);
  const [systemStatus, setSystemStatus] = useState<SystemStatusResponse | null>(null);
  const [probing, setProbing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [autostart, setAutostart] = useState(settings.autostart_enabled);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setDraft(settings);
  }, [settings]);

  useEffect(() => {
    void tauriApi.getRegisteredHotkey().then(setRegisteredHotkey).catch(() => {});
    void tauriApi.isAutostartEnabled().then(setAutostart).catch(() => {});
  }, []);

  const handleSaveSettings = async () => {
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const saved = await tauriApi.saveAppSettings(draft);
      onSettingsChanged(saved);
      const snap = await tauriApi.probeRouting();
      onRoutingUpdated(snap);
      setNotice("Настройки подключения и поведения сохранены.");
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSaving(false);
    }
  };

  const handleProbeAndCheck = async () => {
    setProbing(true);
    setError(null);
    setNotice(null);
    try {
      const snap = await tauriApi.probeRouting();
      onRoutingUpdated(snap);
      if (hasToken) {
        const st = await tauriApi.getSystemStatus();
        setSystemStatus(st);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setProbing(false);
    }
  };

  const handleSaveToken = async () => {
    if (!tokenInput.trim()) return;
    setError(null);
    setNotice(null);
    try {
      const masked = await tauriApi.saveDeviceToken(tokenInput.trim());
      setTokenInput("");
      onTokenStateChanged(true, masked);
      setNotice("Токен сохранён в Windows Credential Manager.");
      const st = await tauriApi.getSystemStatus().catch(() => null);
      if (st) setSystemStatus(st);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  };

  const handleClearToken = async () => {
    setError(null);
    await tauriApi.clearDeviceToken();
    onTokenStateChanged(false, null);
    setSystemStatus(null);
    setNotice("Токен удалён из хранилища.");
  };

  const handleStylePick = async (style: AppUiStyle) => {
    onUiStyleChanged(style);
    try {
      const saved = await tauriApi.syncUiStyle(style);
      onSettingsChanged(saved);
    } catch {
      // local style still applies cleanly
    }
  };

  const handleApplyHotkey = async (hk: string) => {
    setError(null);
    setNotice(null);
    try {
      const actual = await tauriApi.setGlobalHotkey(hk);
      setRegisteredHotkey(actual);
      setDraft((prev) => ({ ...prev, global_hotkey: actual }));
      if (actual !== hk) {
        setNotice(`Комбинация ${hk} занята системой. Активирована резервная клавиша: ${actual}.`);
      } else {
        setNotice(`Глобальная клавиша установлена: ${actual}.`);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  };

  const handleToggleAutostart = async (next: boolean) => {
    setError(null);
    try {
      const actual = await tauriApi.setAutostartEnabled(next);
      setAutostart(actual);
      setDraft((prev) => ({ ...prev, autostart_enabled: actual }));
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  };

  return (
    <div className="max-w-5xl mx-auto p-6 space-y-6">
      <header>
        <h1 className="editorial-heading text-2xl font-bold">Настройки</h1>
        <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
          Адаптивный роутинг ПК ↔ GCP, токен устройства, 3 стиля интерфейса и системные функции
        </p>
      </header>

      {error && (
        <div
          className="p-3 text-xs theme-card"
          style={{ borderColor: "var(--status-danger)", color: "var(--status-danger)" }}
        >
          {error}
        </div>
      )}

      {notice && (
        <div
          className="p-3 text-xs theme-card"
          style={{ borderColor: "var(--status-success)", color: "var(--status-success)" }}
        >
          {notice}
        </div>
      )}

      {/* 1. Adaptive Routing */}
      <section className="p-5 theme-card space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <Server size={18} style={{ color: "var(--accent-primary)" }} />
            <h2 className="text-base font-semibold">Адаптивный роутинг серверов</h2>
          </div>
          <button
            type="button"
            disabled={probing}
            onClick={() => void handleProbeAndCheck()}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <RefreshCw size={13} className={probing ? "animate-spin" : ""} />
            <span>Проверить сейчас</span>
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-2.5">
          {(["auto", "local", "gcp"] as RoutingMode[]).map((mode) => {
            const info = describeRoutingMode(mode);
            const active = draft.routing_mode === mode;
            return (
              <button
                key={mode}
                type="button"
                onClick={() => setDraft({ ...draft, routing_mode: mode })}
                className="p-3 text-left border theme-control cursor-pointer space-y-1"
                style={{
                  backgroundColor: active ? "var(--bg-interactive)" : "var(--bg-elevated)",
                  borderColor: active ? "var(--accent-primary)" : "var(--border-subtle)",
                }}
              >
                <div className="text-xs font-semibold">{info.title}</div>
                <div className="text-[11px] leading-snug" style={{ color: "var(--text-muted)" }}>
                  {info.description}
                </div>
              </button>
            );
          })}
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
          <div>
            <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
              Локальный сервер на ПК
            </label>
            <input
              type="url"
              value={draft.local_url}
              onChange={(e) => setDraft({ ...draft, local_url: e.target.value })}
              className="w-full px-3 py-2 border outline-none theme-control time-value"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            />
          </div>
          <div>
            <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
              Облачный сервер GCP
            </label>
            <input
              type="url"
              value={draft.gcp_url}
              onChange={(e) => setDraft({ ...draft, gcp_url: e.target.value })}
              className="w-full px-3 py-2 border outline-none theme-control time-value"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            />
          </div>
        </div>

        {routing && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
            <div className="p-3 border theme-elevated flex items-center justify-between">
              <div>
                <div className="font-semibold">Локальный узел (ПК)</div>
                <div className="text-[11px]" style={{ color: "var(--text-muted)" }}>
                  {routing.local_health.reachable
                    ? `Онлайн • ${routing.local_health.latency_ms ?? 0} мс`
                    : routing.local_health.error ?? "Недоступен"}
                </div>
              </div>
              <span
                className="w-2.5 h-2.5 rounded-full"
                style={{
                  backgroundColor: routing.local_health.reachable
                    ? "var(--status-success)"
                    : "var(--text-muted)",
                }}
              />
            </div>

            <div className="p-3 border theme-elevated flex items-center justify-between">
              <div>
                <div className="font-semibold">GCP Cloud</div>
                <div className="text-[11px]" style={{ color: "var(--text-muted)" }}>
                  {routing.gcp_health.reachable
                    ? `Онлайн • ${routing.gcp_health.latency_ms ?? 0} мс`
                    : routing.gcp_health.error ?? "Недоступен"}
                </div>
              </div>
              <span
                className="w-2.5 h-2.5 rounded-full"
                style={{
                  backgroundColor: routing.gcp_health.reachable
                    ? "var(--status-success)"
                    : "var(--status-danger)",
                }}
              />
            </div>
          </div>
        )}

        <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
          <div className="text-xs" style={{ color: "var(--text-secondary)" }}>
            {routing ? formatFailoverHint(routing) : ""}
            {systemStatus && ` • Ревизия API: ${systemStatus.build.revision.slice(0, 8)}`}
          </div>
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSaveSettings()}
            className="px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
            style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
          >
            {saving ? "Сохранение…" : "Сохранить адреса и режим"}
          </button>
        </div>
      </section>

      {/* 2. Device Token */}
      <section className="p-5 theme-card space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <KeyRound size={18} style={{ color: "var(--accent-primary)" }} />
            <h2 className="text-base font-semibold">Токен устройства (Windows Credential Manager)</h2>
          </div>
          <div className="flex items-center gap-1.5 text-xs">
            <ShieldCheck
              size={15}
              style={{ color: hasToken ? "var(--status-success)" : "var(--text-muted)" }}
            />
            <span className="time-value" style={{ color: "var(--text-secondary)" }}>
              {hasToken ? `Сохранён: ${maskedToken ?? "••••"}` : "Не задан"}
            </span>
          </div>
        </div>

        <div className="flex flex-wrap gap-2">
          <input
            type="password"
            value={tokenInput}
            onChange={(e) => setTokenInput(e.target.value)}
            placeholder="Вставьте device_api_token…"
            className="flex-1 min-w-[240px] px-3 py-2 text-xs border outline-none theme-control"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-primary)",
            }}
          />
          <button
            type="button"
            disabled={!tokenInput.trim()}
            onClick={() => void handleSaveToken()}
            className="px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
            style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
          >
            Сохранить токен
          </button>
          {hasToken && (
            <button
              type="button"
              onClick={() => void handleClearToken()}
              className="inline-flex items-center gap-1 px-3 py-2 text-xs border theme-control cursor-pointer"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--status-danger)",
                color: "var(--status-danger)",
              }}
            >
              <Trash2 size={13} />
              <span>Удалить</span>
            </button>
          )}
        </div>
      </section>

      {/* 3. UI Style Picker (Obsidian / Focus / Paper) */}
      <section className="p-5 theme-card space-y-4">
        <div className="flex items-center gap-2">
          <Palette size={18} style={{ color: "var(--accent-primary)" }} />
          <h2 className="text-base font-semibold">Стиль интерфейса</h2>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
          {(["obsidian", "focus", "paper"] as AppUiStyle[]).map((id) => {
            const t = ASSISTANT_THEMES[id];
            const active = uiStyle === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => void handleStylePick(id)}
                className="p-4 text-left border cursor-pointer transition-all space-y-3"
                style={{
                  borderRadius: `${t.cardCorner}px`,
                  backgroundColor: t.canvas,
                  color: t.textPrimary,
                  borderColor: active ? t.accentPrimary : t.borderStrong,
                  boxShadow: active ? `0 0 0 2px ${t.accentPrimary}` : "none",
                }}
              >
                <div className="flex items-center justify-between">
                  <span
                    className="font-bold text-sm"
                    style={{
                      fontFamily: t.useEditorialSerifHeaders
                        ? "Georgia, Cambria, serif"
                        : "inherit",
                    }}
                  >
                    {t.label}
                  </span>
                  {active && <CheckCircle2 size={16} style={{ color: t.accentPrimary }} />}
                </div>

                {/* Mini wireframe preview */}
                <div
                  className="p-2.5 border space-y-2"
                  style={{
                    backgroundColor: t.surface,
                    borderColor: t.borderSubtle,
                    borderRadius: `${t.controlCorner}px`,
                  }}
                >
                  <div className="flex items-center justify-between">
                    <div
                      className="h-2.5 w-20 rounded"
                      style={{ backgroundColor: t.textPrimary, opacity: 0.85 }}
                    />
                    <div
                      className="h-2.5 w-9 rounded text-[8px]"
                      style={{ backgroundColor: t.accentPrimary }}
                    />
                  </div>
                  <div
                    className="h-2 w-28 rounded"
                    style={{ backgroundColor: t.textSecondary, opacity: 0.55 }}
                  />
                </div>

                <p className="text-[11px] leading-snug" style={{ color: t.textSecondary }}>
                  {t.subtitle}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* 4. Windows Desktop Features */}
      <section className="p-5 theme-card space-y-4 text-xs">
        <div className="flex items-center gap-2">
          <Keyboard size={18} style={{ color: "var(--accent-primary)" }} />
          <h2 className="text-base font-semibold">Функции Windows и горячие клавиши</h2>
        </div>

        <div className="space-y-2">
          <div style={{ color: "var(--text-secondary)" }}>
            Глобальный вызов Командной строки (сейчас активна:{" "}
            <strong className="time-value" style={{ color: "var(--accent-primary)" }}>
              {registeredHotkey}
            </strong>
            )
          </div>
          <div className="flex flex-wrap gap-2">
            {HOTKEY_PRESETS.map((hk) => (
              <button
                key={hk}
                type="button"
                onClick={() => void handleApplyHotkey(hk)}
                className="px-3 py-1.5 border theme-control cursor-pointer time-value"
                style={{
                  backgroundColor:
                    registeredHotkey === hk ? "var(--bg-interactive)" : "var(--bg-elevated)",
                  borderColor:
                    registeredHotkey === hk ? "var(--accent-primary)" : "var(--border-subtle)",
                  color:
                    registeredHotkey === hk ? "var(--accent-primary)" : "var(--text-secondary)",
                }}
              >
                {hk}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={autostart}
              onChange={(e) => void handleToggleAutostart(e.target.checked)}
            />
            <span>Запускать вместе с Windows (для адаптивного роутинга)</span>
          </label>

          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={draft.minimize_to_tray}
              onChange={(e) => setDraft({ ...draft, minimize_to_tray: e.target.checked })}
            />
            <span>Сворачивать в системный трей при закрытии окна</span>
          </label>

          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={draft.notifications_enabled}
              onChange={(e) => setDraft({ ...draft, notifications_enabled: e.target.checked })}
            />
            <span>Системные уведомления Windows о задачах и проверках</span>
          </label>

          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={draft.focus_pill_auto}
              onChange={(e) => setDraft({ ...draft, focus_pill_auto: e.target.checked })}
            />
            <span>Показывать Капсулу фокуса при активной задаче</span>
          </label>
        </div>

        <div className="flex justify-between items-center pt-1">
          <button
            type="button"
            onClick={() =>
              void tauriApi
                .sendDesktopNotification(
                  "Секретарь на связи",
                  "Уведомления Windows работают корректно."
                )
                .catch((e) => setError(String(e)))
            }
            className="inline-flex items-center gap-1.5 px-3 py-2 border theme-control cursor-pointer"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <Bell size={13} />
            <span>Тестовое уведомление</span>
          </button>

          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSaveSettings()}
            className="px-4 py-2 font-semibold theme-control cursor-pointer disabled:opacity-50"
            style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
          >
            Сохранить настройки
          </button>
        </div>
      </section>
    </div>
  );
}
