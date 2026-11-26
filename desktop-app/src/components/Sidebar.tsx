import {
  BookOpen,
  CalendarDays,
  Command,
  LayoutDashboard,
  Mic,
  PictureInPicture2,
  RefreshCw,
  Settings,
  UserCog,
} from "lucide-react";
import { formatRoutingBadge } from "../lib/adaptiveRouter";
import { ASSISTANT_THEMES, type AppUiStyle } from "../styles/themes";
import type { RoutingSnapshot } from "../types/api";

export type NavTab = "dashboard" | "schedule" | "voice" | "study" | "persona" | "settings";

interface SidebarProps {
  activeTab: NavTab;
  onSelectTab: (tab: NavTab) => void;
  routing: RoutingSnapshot | null;
  probing: boolean;
  onProbeRouting: () => void;
  onToggleCommandBar: () => void;
  onToggleFocusPill: () => void;
  focusPillOpen: boolean;
  activeTaskCount?: number;
  uiStyle?: AppUiStyle;
  onSelectUiStyle?: (style: AppUiStyle) => void;
}

const NAV_ITEMS: Array<{ id: NavTab; label: string; icon: typeof LayoutDashboard }> = [
  { id: "dashboard", label: "Пульт дня", icon: LayoutDashboard },
  { id: "schedule", label: "План и неделя", icon: CalendarDays },
  { id: "voice", label: "Голос Live", icon: Mic },
  { id: "study", label: "Учёба и конспекты", icon: BookOpen },
  { id: "persona", label: "Профиль", icon: UserCog },
  { id: "settings", label: "Настройки", icon: Settings },
];

export function Sidebar({
  activeTab,
  onSelectTab,
  routing,
  probing,
  onProbeRouting,
  onToggleCommandBar,
  onToggleFocusPill,
  focusPillOpen,
  activeTaskCount = 0,
  uiStyle = "obsidian",
  onSelectUiStyle,
}: SidebarProps) {
  const badge = formatRoutingBadge(routing);
  const dotColor =
    badge.tone === "success"
      ? "var(--status-success)"
      : badge.tone === "info"
        ? "var(--accent-info)"
        : "var(--status-danger)";

  return (
    <aside className="w-64 shrink-0 m-3 mr-0 p-3.5 flex flex-col justify-between glass-rail select-none relative z-10">
      <div className="space-y-4">
        {/* Compact workspace status header */}
        <div
          className="px-2.5 py-2 glass-elevated flex items-center justify-between gap-2"
          style={{ borderRadius: "var(--radius-control)" }}
        >
          <div>
            <div className="text-[11px] font-semibold uppercase tracking-wider" style={{ color: "var(--text-muted)" }}>
              Рабочее пространство
            </div>
            <div className="text-xs font-medium mt-0.5" style={{ color: "var(--text-primary)" }}>
              Личный секретарь
            </div>
          </div>
        </div>

        <nav className="space-y-1">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => onSelectTab(item.id)}
                className="relative w-full flex items-center justify-between gap-2 px-3 py-2.5 text-sm font-medium theme-control cursor-pointer transition-all text-left"
                style={{
                  backgroundColor: active ? "var(--glass-interactive)" : "transparent",
                  color: active ? "var(--text-primary)" : "var(--text-secondary)",
                  border: active ? "1px solid var(--glass-border-strong)" : "1px solid transparent",
                  boxShadow: active ? "inset 0 1px 0 var(--glass-specular)" : "none",
                }}
              >
                {active && (
                  <span
                    className="absolute left-1 top-2 bottom-2 w-1 rounded-full"
                    style={{
                      backgroundColor: "var(--accent-primary)",
                      boxShadow: "var(--accent-glow)",
                    }}
                  />
                )}
                <span className="flex items-center gap-3 pl-1 min-w-0">
                  <Icon
                    size={17}
                    style={{ color: active ? "var(--accent-primary)" : "var(--text-muted)" }}
                  />
                  <span className="truncate">{item.label}</span>
                </span>

                {item.id === "schedule" && activeTaskCount > 0 && (
                  <span
                    className="px-2 py-0.5 text-[10px] font-semibold glass-pill time-value"
                    style={{
                      backgroundColor: "var(--glass-elevated)",
                      color: "var(--accent-primary)",
                      border: "1px solid var(--glass-border)",
                    }}
                  >
                    {activeTaskCount}
                  </span>
                )}
              </button>
            );
          })}
        </nav>
      </div>

      <div className="space-y-2.5 pt-3 border-t" style={{ borderColor: "var(--glass-border)" }}>
        {/* 1-click quick Glassmorphism theme mood switcher */}
        {onSelectUiStyle && (
          <div
            className="grid grid-cols-3 gap-1 p-1 glass-elevated"
            style={{ borderRadius: "var(--radius-control)" }}
          >
            {(["obsidian", "focus", "paper"] as AppUiStyle[]).map((styleId) => {
              const t = ASSISTANT_THEMES[styleId];
              const isCurrent = uiStyle === styleId;
              return (
                <button
                  key={styleId}
                  type="button"
                  onClick={() => onSelectUiStyle(styleId)}
                  className="py-1.5 px-1 text-[11px] font-medium theme-control cursor-pointer transition-all text-center truncate"
                  style={{
                    backgroundColor: isCurrent ? "var(--accent-primary)" : "transparent",
                    color: isCurrent ? "var(--on-accent)" : "var(--text-secondary)",
                    boxShadow: isCurrent ? "var(--accent-glow)" : "none",
                  }}
                  title={t.subtitle}
                >
                  {t.label}
                </button>
              );
            })}
          </div>
        )}

        <div className="grid grid-cols-2 gap-1.5">
          <button
            type="button"
            onClick={onToggleCommandBar}
            className="flex items-center justify-center gap-1.5 px-2.5 py-2 text-xs glass-btn-secondary cursor-pointer"
            title="Быстрая строка поверх окон"
          >
            <Command size={13} />
            <span>Строка</span>
          </button>

          <button
            type="button"
            onClick={onToggleFocusPill}
            className="flex items-center justify-center gap-1.5 px-2.5 py-2 text-xs glass-btn-secondary cursor-pointer"
            style={{
              borderColor: focusPillOpen ? "var(--accent-primary)" : undefined,
              color: focusPillOpen ? "var(--accent-primary)" : undefined,
            }}
            title="Показать / скрыть плавающую капсулу фокуса"
          >
            <PictureInPicture2 size={13} />
            <span>Капсула</span>
          </button>
        </div>

        <button
          type="button"
          onClick={onProbeRouting}
          className="w-full p-2.5 text-left glass-elevated cursor-pointer hover:brightness-110 transition-all"
          title="Нажмите, чтобы проверить локальный ПК-сервер и GCP"
        >
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              <span
                className="w-2.5 h-2.5 rounded-full shrink-0"
                style={{ backgroundColor: dotColor, boxShadow: `0 0 10px ${dotColor}` }}
              />
              <span className="text-xs font-medium truncate time-value">{badge.label}</span>
            </div>
            <RefreshCw
              size={13}
              className={probing ? "animate-spin shrink-0" : "shrink-0"}
              style={{ color: "var(--text-muted)" }}
            />
          </div>
          <div className="text-[11px] truncate mt-1" style={{ color: "var(--text-muted)" }}>
            {badge.detail}
          </div>
        </button>
      </div>
    </aside>
  );
}
