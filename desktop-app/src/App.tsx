import { useEffect, useState } from "react";
import { AmbientBackdrop } from "./components/AmbientBackdrop";
import { Sidebar, type NavTab } from "./components/Sidebar";
import { TitleBar } from "./components/TitleBar";
import { subscribeEvent, tauriApi } from "./lib/tauriBridge";
import { isActiveTaskStatus } from "./lib/taskOrganizer";
import { DashboardPage } from "./pages/DashboardPage";
import { PersonaPage } from "./pages/PersonaPage";
import { SchedulePage } from "./pages/SchedulePage";
import { SettingsPage } from "./pages/SettingsPage";
import { StudyPage } from "./pages/StudyPage";
import { VoicePage } from "./pages/VoicePage";
import { applyThemeToDocument, normalizeUiStyle, type AppUiStyle } from "./styles/themes";
import type { AppSettings, RoutingSnapshot } from "./types/api";
import { CommandBarWindow } from "./windows/CommandBarWindow";
import { FocusPillWindow } from "./windows/FocusPillWindow";

const DEFAULT_SETTINGS: AppSettings = {
  routing_mode: "auto",
  local_url: "http://127.0.0.1:8000",
  gcp_url: "https://api.example.com",
  ui_style: "obsidian",
  global_hotkey: "Alt+Space",
  minimize_to_tray: true,
  notifications_enabled: true,
  focus_pill_auto: true,
  autostart_enabled: false,
};

export function App() {
  const hash = typeof window !== "undefined" ? window.location.hash : "";
  const [uiStyle, setUiStyle] = useState<AppUiStyle>(() =>
    normalizeUiStyle(localStorage.getItem("secretary_ui_style"))
  );
  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
  const [routing, setRouting] = useState<RoutingSnapshot | null>(null);
  const [probing, setProbing] = useState(false);
  const [hasToken, setHasToken] = useState(false);
  const [maskedToken, setMaskedToken] = useState<string | null>(null);
  const [registeredHotkey, setRegisteredHotkey] = useState(DEFAULT_SETTINGS.global_hotkey);
  const [activeTaskCount, setActiveTaskCount] = useState(0);
  const [activeTab, setActiveTab] = useState<NavTab>("dashboard");
  const [refreshTrigger, setRefreshTrigger] = useState(0);
  const [focusPillOpen, setFocusPillOpen] = useState(false);

  useEffect(() => {
    applyThemeToDocument(uiStyle);
    try {
      localStorage.setItem("secretary_ui_style", uiStyle);
    } catch {
      // ignore storage errors
    }
  }, [uiStyle]);

  useEffect(() => {
    const boot = async () => {
      try {
        const [loadedSettings, snap, hasTok, masked, hk] = await Promise.all([
          tauriApi.getAppSettings(),
          tauriApi.getRoutingSnapshot(),
          tauriApi.hasDeviceToken(),
          tauriApi.getMaskedDeviceToken(),
          tauriApi.getRegisteredHotkey().catch(() => DEFAULT_SETTINGS.global_hotkey),
        ]);
        setSettings(loadedSettings);
        setUiStyle(normalizeUiStyle(loadedSettings.ui_style));
        setRouting(snap);
        setHasToken(hasTok);
        setMaskedToken(masked);
        setRegisteredHotkey(hk);
        if (hasTok && !hash) {
          const today = await tauriApi.getTodayTasks().catch(() => null);
          if (today) {
            setActiveTaskCount(today.tasks.filter((t) => isActiveTaskStatus(t.status)).length);
            if (loadedSettings.focus_pill_auto && today.tasks.some((t) => t.status === "in_progress")) {
              await tauriApi.showFocusPill().catch(() => {});
              setFocusPillOpen(true);
            }
          }
        }
      } catch {
        // Fallback when rendered outside Tauri during Vitest or browser preview
      }
    };
    void boot();

    const u1 = subscribeEvent<string>("ui-style-changed", (nextStyle) => {
      setUiStyle(normalizeUiStyle(nextStyle));
    });
    const u2 = subscribeEvent<RoutingSnapshot>("routing-status-changed", (snap) => {
      setRouting(snap);
    });
    const u3 = subscribeEvent("tasks-updated", () => {
      setRefreshTrigger((n) => n + 1);
    });
    const u4 = subscribeEvent("tasks-background-tick", () => {
      setRefreshTrigger((n) => n + 1);
    });

    return () => {
      void u1.then((fn) => fn());
      void u2.then((fn) => fn());
      void u3.then((fn) => fn());
      void u4.then((fn) => fn());
    };
  }, [hash]);

  useEffect(() => {
    if (!hasToken || hash) return;
    void tauriApi
      .getTodayTasks()
      .then((res) => {
        setActiveTaskCount(res.tasks.filter((t) => isActiveTaskStatus(t.status)).length);
      })
      .catch(() => {});
  }, [hasToken, refreshTrigger, hash]);

  if (hash === "#command-bar") {
    return <CommandBarWindow />;
  }
  if (hash === "#focus-pill") {
    return <FocusPillWindow />;
  }

  const handleProbe = async () => {
    setProbing(true);
    try {
      const snap = await tauriApi.probeRouting();
      setRouting(snap);
    } finally {
      setProbing(false);
    }
  };

  const handleQuickStyleSwitch = (nextStyle: AppUiStyle) => {
    setUiStyle(nextStyle);
    void tauriApi.syncUiStyle(nextStyle).then(setSettings).catch(() => {});
  };

  return (
    <div
      className="h-screen w-screen flex flex-col overflow-hidden relative"
      style={{ color: "var(--text-primary)" }}
    >
      <AmbientBackdrop />

      <TitleBar
        activeTab={activeTab}
        routing={routing}
        probing={probing}
        registeredHotkey={registeredHotkey}
        focusPillOpen={focusPillOpen}
        onProbeRouting={() => void handleProbe()}
        onOpenCommandBar={() => void tauriApi.toggleCommandBar()}
        onToggleFocusPill={async () => {
          const open = await tauriApi.toggleFocusPill().catch(() => false);
          setFocusPillOpen(open);
        }}
      />

      <div className="flex-1 min-h-0 flex relative z-10">
        <Sidebar
          activeTab={activeTab}
          onSelectTab={setActiveTab}
          routing={routing}
          probing={probing}
          onProbeRouting={() => void handleProbe()}
          onToggleCommandBar={() => void tauriApi.toggleCommandBar()}
          onToggleFocusPill={async () => {
            const open = await tauriApi.toggleFocusPill().catch(() => false);
            setFocusPillOpen(open);
          }}
          focusPillOpen={focusPillOpen}
          activeTaskCount={activeTaskCount}
          uiStyle={uiStyle}
          onSelectUiStyle={handleQuickStyleSwitch}
        />

        <main className="flex-1 overflow-y-auto relative z-10">
          {activeTab === "dashboard" && (
            <DashboardPage
              hasToken={hasToken}
              onOpenSettings={() => setActiveTab("settings")}
              refreshTrigger={refreshTrigger}
            />
          )}
          {activeTab === "schedule" && (
            <SchedulePage hasToken={hasToken} refreshTrigger={refreshTrigger} />
          )}
          {activeTab === "voice" && (
            <VoicePage
              hasToken={hasToken}
              onTasksMutated={() => setRefreshTrigger((n) => n + 1)}
            />
          )}
          {activeTab === "study" && (
            <StudyPage hasToken={hasToken} refreshTrigger={refreshTrigger} />
          )}
          {activeTab === "persona" && <PersonaPage hasToken={hasToken} />}
          {activeTab === "settings" && (
            <SettingsPage
              settings={settings}
              routing={routing}
              hasToken={hasToken}
              maskedToken={maskedToken}
              uiStyle={uiStyle}
              onSettingsChanged={setSettings}
              onRoutingUpdated={setRouting}
              onTokenStateChanged={(has, masked) => {
                setHasToken(has);
                setMaskedToken(masked);
                setRefreshTrigger((n) => n + 1);
              }}
              onUiStyleChanged={setUiStyle}
              onHotkeyChanged={setRegisteredHotkey}
            />
          )}
        </main>
      </div>
    </div>
  );
}
export default App;
