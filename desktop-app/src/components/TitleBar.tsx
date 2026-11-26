import { getCurrentWindow } from "@tauri-apps/api/window";
import {
  Copy,
  Minus,
  PictureInPicture2,
  RefreshCw,
  Search,
  Square,
  X,
} from "lucide-react";
import { useEffect, useState } from "react";
import { formatRoutingBadge } from "../lib/adaptiveRouter";
import { isTauriRuntime } from "../lib/tauriBridge";
import type { RoutingSnapshot } from "../types/api";
import type { NavTab } from "./Sidebar";

const TAB_TITLES: Record<NavTab, string> = {
  dashboard: "Пульт дня",
  schedule: "План и неделя",
  voice: "Голос Live",
  study: "Учёба и конспекты",
  persona: "Профиль",
  settings: "Настройки",
};

interface TitleBarProps {
  activeTab: NavTab;
  routing: RoutingSnapshot | null;
  probing: boolean;
  registeredHotkey: string;
  focusPillOpen: boolean;
  onProbeRouting: () => void;
  onOpenCommandBar: () => void;
  onToggleFocusPill: () => void;
}

export function TitleBar({
  activeTab,
  routing,
  probing,
  registeredHotkey,
  focusPillOpen,
  onProbeRouting,
  onOpenCommandBar,
  onToggleFocusPill,
}: TitleBarProps) {
  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    if (!isTauriRuntime()) return;
    const win = getCurrentWindow();
    void win.isMaximized().then(setMaximized).catch(() => {});
    const unlistenPromise = win.onResized(() => {
      void win.isMaximized().then(setMaximized).catch(() => {});
    });
    return () => {
      void unlistenPromise.then((fn) => fn());
    };
  }, []);

  const badge = formatRoutingBadge(routing);
  const dotColor =
    badge.tone === "success"
      ? "var(--status-success)"
      : badge.tone === "info"
        ? "var(--accent-info)"
        : "var(--status-danger)";

  const handleMinimize = () => {
    if (!isTauriRuntime()) return;
    void getCurrentWindow().minimize();
  };

  const handleToggleMaximize = () => {
    if (!isTauriRuntime()) return;
    void getCurrentWindow().toggleMaximize();
  };

  const handleClose = () => {
    if (!isTauriRuntime()) return;
    void getCurrentWindow().close();
  };

  return (
    <header
      data-tauri-drag-region
      className="h-12 shrink-0 px-3.5 flex items-center justify-between gap-3 glass-topbar select-none relative z-20"
    >
      {/* Left: Brand + Active Page Pill */}
      <div data-tauri-drag-region className="flex items-center gap-2.5 min-w-0">
        <div
          data-tauri-drag-region
          className="w-7 h-7 rounded-xl flex items-center justify-center font-bold text-xs shadow-sm shrink-0"
          style={{
            backgroundImage: "var(--spectrum-gradient)",
            color: "#FFFFFF",
            boxShadow: "var(--accent-glow)",
          }}
        >
          С
        </div>
        <span data-tauri-drag-region className="editorial-heading text-sm font-bold tracking-tight">
          Секретарь
        </span>
        <span
          data-tauri-drag-region
          className="hidden sm:inline-flex items-center px-2.5 py-0.5 text-[11px] font-medium glass-pill border"
          style={{
            backgroundColor: "var(--glass-elevated)",
            borderColor: "var(--glass-border)",
            color: "var(--text-secondary)",
          }}
        >
          {TAB_TITLES[activeTab]}
        </span>
      </div>

      {/* Center: Spotlight Quick Command Trigger */}
      <button
        type="button"
        onClick={onOpenCommandBar}
        className="flex items-center justify-between gap-3 w-full max-w-md px-3.5 py-1.5 text-xs glass-pill border cursor-pointer transition-all hover:brightness-110"
        style={{
          backgroundColor: "var(--glass-input-bg)",
          borderColor: "var(--glass-border)",
          color: "var(--text-secondary)",
          boxShadow: "inset 0 1px 0 var(--glass-specular)",
        }}
        title="Открыть быструю командную строку поверх всех окон"
      >
        <span className="inline-flex items-center gap-2 truncate">
          <Search size={13} style={{ color: "var(--accent-primary)" }} />
          <span className="truncate">Спросить секретаря или захватить экран…</span>
        </span>
        <kbd
          className="px-2 py-0.5 text-[10px] font-mono rounded-md border shrink-0 time-value"
          style={{
            backgroundColor: "var(--glass-elevated)",
            borderColor: "var(--glass-border-strong)",
            color: "var(--text-primary)",
          }}
        >
          {registeredHotkey}
        </kbd>
      </button>

      {/* Right: Adaptive Routing Beacon + Focus Pill + Window Controls */}
      <div className="flex items-center gap-1.5 shrink-0">
        <button
          type="button"
          onClick={onProbeRouting}
          className="hidden md:inline-flex items-center gap-2 px-2.5 py-1 text-[11px] glass-pill border cursor-pointer transition-colors"
          style={{
            backgroundColor: "var(--glass-elevated)",
            borderColor: "var(--glass-border)",
            color: "var(--text-secondary)",
          }}
          title={`${badge.detail} — нажмите для проверки серверов`}
        >
          <span
            className="w-2 h-2 rounded-full shrink-0"
            style={{ backgroundColor: dotColor, boxShadow: `0 0 8px ${dotColor}` }}
          />
          <span className="time-value font-medium">{badge.label}</span>
          <RefreshCw size={11} className={probing ? "animate-spin" : ""} />
        </button>

        <button
          type="button"
          onClick={onToggleFocusPill}
          className="inline-flex items-center gap-1.5 px-2.5 py-1 text-[11px] glass-pill border cursor-pointer transition-colors"
          style={{
            backgroundColor: focusPillOpen ? "var(--glass-interactive)" : "var(--glass-elevated)",
            borderColor: focusPillOpen ? "var(--accent-primary)" : "var(--glass-border)",
            color: focusPillOpen ? "var(--accent-primary)" : "var(--text-secondary)",
          }}
          title="Показать / скрыть плавающую капсулу фокуса"
        >
          <PictureInPicture2 size={12} />
          <span className="hidden lg:inline">Капсула</span>
        </button>

        <div className="w-px h-4 mx-1" style={{ backgroundColor: "var(--glass-border)" }} />

        <button
          type="button"
          onClick={handleMinimize}
          aria-label="Свернуть окно"
          className="w-7 h-7 flex items-center justify-center rounded-lg cursor-pointer transition-colors hover:bg-white/10"
          style={{ color: "var(--text-secondary)" }}
        >
          <Minus size={14} />
        </button>
        <button
          type="button"
          onClick={handleToggleMaximize}
          aria-label={maximized ? "Восстановить размер окна" : "Развернуть окно"}
          className="w-7 h-7 flex items-center justify-center rounded-lg cursor-pointer transition-colors hover:bg-white/10"
          style={{ color: "var(--text-secondary)" }}
        >
          {maximized ? <Copy size={12} /> : <Square size={12} />}
        </button>
        <button
          type="button"
          onClick={handleClose}
          aria-label="Закрыть окно"
          className="w-7 h-7 flex items-center justify-center rounded-lg cursor-pointer transition-colors hover:bg-rose-500/80 hover:text-white"
          style={{ color: "var(--text-secondary)" }}
        >
          <X size={14} />
        </button>
      </div>
    </header>
  );
}
