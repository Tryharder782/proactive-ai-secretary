import {
  ArrowRight,
  Bell,
  CheckCircle2,
  KeyRound,
  Keyboard,
  Laptop,
  Palette,
  RefreshCw,
  Server,
  ShieldCheck,
  Trash2,
} from "lucide-react";
import { useEffect, useState } from "react";
import { GlassToggle } from "../components/GlassToggle";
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
  onHotkeyChanged?: (hotkey: string) => void;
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
  onHotkeyChanged,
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
      onHotkeyChanged?.(actual);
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
          Адаптивный роутинг ПК ↔ GCP, токен устройства, 3 стиля стекла и системные функции
        </p>
      </header>

      {error && (
        <div
          className="p-3 text-xs glass-panel"
          style={{ borderColor: "var(--status-danger)", color: "var(--status-danger)" }}
        >
          {error}
        </div>
      )}

      {notice && (
        <div
          className="p-3 text-xs glass-panel"
          style={{ borderColor: "var(--status-success)", color: "var(--status-success)" }}
        >
          {notice}
        </div>
      )}

      {/* 1. Adaptive Routing Glass Topology */}
      <section className="p-5 glass-panel space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <Server size={18} style={{ color: "var(--accent-primary)" }} />
            <h2 className="text-base font-semibold">Адаптивный роутинг серверов</h2>
          </div>
          <button
            type="button"
            disabled={probing}
            onClick={() => void handleProbeAndCheck()}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs glass-btn-secondary cursor-pointer disabled:opacity-50"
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
                className="p-3.5 text-left glass-elevated cursor-pointer space-y-1 transition-all"
                style={{
                  backgroundColor: active ? "var(--glass-interactive)" : undefined,
                  borderColor: active ? "var(--accent-primary)" : undefined,
                  boxShadow: active ? "var(--accent-glow)" : undefined,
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

        {/* Visual Routing Flow Diagram */}
        {routing && (
          <div className="p-3.5 glass-elevated flex flex-col md:flex-row items-center justify-between gap-3 text-xs">
            <div className="flex items-center gap-2 px-3 py-1.5 glass-pill border" style={{ borderColor: "var(--glass-border)" }}>
              <Laptop size={14} style={{ color: "var(--accent-primary)" }} />
              <span className="font-medium">Этот ПК</span>
            </div>

            <ArrowRight size={14} className="hidden md:block opacity-50" />

            <div className="flex-1 w-full grid grid-cols-1 md:grid-cols-2 gap-2.5">
              <div
                className="p-3 glass-elevated flex items-center justify-between"
                style={{
                  borderColor:
                    routing.active_node === "local" ? "var(--status-success)" : undefined,
                }}
              >
                <div>
                  <div className="font-semibold">Локальный узел (ПК)</div>
                  <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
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
                    boxShadow: routing.local_health.reachable
                      ? "0 0 10px var(--status-success)"
                      : "none",
                  }}
                />
              </div>

              <div
                className="p-3 glass-elevated flex items-center justify-between"
                style={{
                  borderColor:
                    routing.active_node === "gcp" ? "var(--accent-info)" : undefined,
                }}
              >
                <div>
                  <div className="font-semibold">GCP Cloud</div>
                  <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
                    {routing.gcp_health.reachable
                      ? `Онлайн • ${routing.gcp_health.latency_ms ?? 0} мс`
                      : routing.gcp_health.error ?? "Недоступен"}
                  </div>
                </div>
                <span
                  className="w-2.5 h-2.5 rounded-full"
                  style={{
                    backgroundColor: routing.gcp_health.reachable
                      ? "var(--accent-info)"
                      : "var(--status-danger)",
                    boxShadow: routing.gcp_health.reachable
                      ? "0 0 10px var(--accent-info)"
                      : "none",
                  }}
                />
              </div>
            </div>
          </div>
        )}

        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
          <div>
            <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
              Локальный сервер на ПК
            </label>
            <input
              type="url"
              value={draft.local_url}
              onChange={(e) => setDraft({ ...draft, local_url: e.target.value })}
              className="w-full px-3 py-2 glass-input time-value"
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
              className="w-full px-3 py-2 glass-input time-value"
            />
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
          <div className="text-xs" style={{ color: "var(--text-secondary)" }}>
            {routing ? formatFailoverHint(routing) : ""}
            {systemStatus && ` • Ревизия API: ${systemStatus.build.revision.slice(0, 8)}`}
          </div>
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSaveSettings()}
            className="px-4 py-2 text-xs font-semibold glass-btn-primary cursor-pointer disabled:opacity-50"
          >
            {saving ? "Сохранение…" : "Сохранить адреса и режим"}
          </button>
        </div>
      </section>

      {/* 2. Credential Vault Glass Card */}
      <section className="p-5 glass-panel space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <KeyRound size={18} style={{ color: "var(--accent-primary)" }} />
            <h2 className="text-base font-semibold">
              Токен устройства (Windows Credential Manager)
            </h2>
          </div>
          <div className="flex items-center gap-1.5 text-xs px-2.5 py-1 glass-pill glass-elevated">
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
            className="flex-1 min-w-[240px] px-3 py-2 text-xs glass-input"
          />
          <button
            type="button"
            disabled={!tokenInput.trim()}
            onClick={() => void handleSaveToken()}
            className="px-4 py-2 text-xs font-semibold glass-btn-primary cursor-pointer disabled:opacity-50"
          >
            Сохранить токен
          </button>
          {hasToken && (
            <button
              type="button"
              onClick={() => void handleClearToken()}
              className="inline-flex items-center gap-1 px-3 py-2 text-xs glass-btn-danger cursor-pointer"
            >
              <Trash2 size={13} />
              <span>Удалить</span>
            </button>
          )}
        </div>
      </section>

      {/* 3. Glassmorphism Theme Gallery */}
      <section className="p-5 glass-panel space-y-4">
        <div className="flex items-center gap-2">
          <Palette size={18} style={{ color: "var(--accent-primary)" }} />
          <h2 className="text-base font-semibold">Стиль стекла и интерфейса</h2>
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
                className="relative overflow-hidden p-4 text-left border cursor-pointer transition-all space-y-3"
                style={{
                  borderRadius: `${t.cardCorner}px`,
                  backgroundColor: t.canvas,
                  color: t.textPrimary,
                  borderColor: active ? t.accentPrimary : t.borderStrong,
                  boxShadow: active ? `0 0 0 2px ${t.accentPrimary}` : "none",
                }}
              >
                {/* Mini aurora orbs inside preview */}
                <div
                  aria-hidden="true"
                  className="absolute -top-6 -right-6 w-24 h-24 rounded-full pointer-events-none"
                  style={{
                    background: `radial-gradient(circle, ${t.orbPrimary} 0%, transparent 70%)`,
                    filter: "blur(14px)",
                  }}
                />
                <div
                  aria-hidden="true"
                  className="absolute -bottom-6 -left-6 w-20 h-20 rounded-full pointer-events-none"
                  style={{
                    background: `radial-gradient(circle, ${t.orbSecondary} 0%, transparent 70%)`,
                    filter: "blur(14px)",
                  }}
                />

                <div className="relative z-10 flex items-center justify-between">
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

                <div
                  className="relative z-10 p-2.5 border space-y-2 backdrop-blur-md"
                  style={{
                    backgroundColor: t.glassSurface,
                    borderColor: t.glassBorderStrong,
                    borderRadius: `${t.controlCorner}px`,
                    boxShadow: t.glassInnerRim,
                  }}
                >
                  <div className="flex items-center justify-between">
                    <div
                      className="h-2.5 w-20 rounded"
                      style={{ backgroundColor: t.textPrimary, opacity: 0.85 }}
                    />
                    <div
                      className="h-2.5 w-9 rounded"
                      style={{ backgroundColor: t.accentPrimary }}
                    />
                  </div>
                  <div
                    className="h-2 w-28 rounded"
                    style={{ backgroundColor: t.textSecondary, opacity: 0.6 }}
                  />
                </div>

                <p className="relative z-10 text-[11px] leading-snug" style={{ color: t.textSecondary }}>
                  {t.subtitle}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* 4. Windows Desktop Features */}
      <section className="p-5 glass-panel space-y-4 text-xs">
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
                className="px-3.5 py-1.5 glass-btn-secondary cursor-pointer time-value"
                style={{
                  backgroundColor:
                    registeredHotkey === hk ? "var(--glass-interactive)" : undefined,
                  borderColor:
                    registeredHotkey === hk ? "var(--accent-primary)" : undefined,
                  color: registeredHotkey === hk ? "var(--accent-primary)" : undefined,
                }}
              >
                {hk}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5 pt-2 border-t" style={{ borderColor: "var(--glass-border)" }}>
          <GlassToggle
            checked={autostart}
            onChange={(v) => void handleToggleAutostart(v)}
            label="Запускать вместе с Windows"
            description="Держит быстрый клиент и роутинг наготове"
          />

          <GlassToggle
            checked={draft.minimize_to_tray}
            onChange={(v) => setDraft({ ...draft, minimize_to_tray: v })}
            label="Сворачивать в системный трей"
            description="Крестик скрывает окно в фон"
          />

          <GlassToggle
            checked={draft.notifications_enabled}
            onChange={(v) => setDraft({ ...draft, notifications_enabled: v })}
            label="Системные уведомления Windows"
            description="Toast-напоминания о задачах и проверках"
          />

          <GlassToggle
            checked={draft.focus_pill_auto}
            onChange={(v) => setDraft({ ...draft, focus_pill_auto: v })}
            label="Автопоказ Капсулы фокуса"
            description="Показывать пилюлю при активной задаче"
          />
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
            className="inline-flex items-center gap-1.5 px-3 py-2 glass-btn-secondary cursor-pointer"
          >
            <Bell size={13} />
            <span>Тестовое уведомление</span>
          </button>

          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSaveSettings()}
            className="px-4 py-2 font-semibold glass-btn-primary cursor-pointer disabled:opacity-50"
          >
            Сохранить настройки
          </button>
        </div>
      </section>
    </div>
  );
}
