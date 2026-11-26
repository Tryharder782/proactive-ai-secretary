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
}: SidebarProps) {
  const badge = formatRoutingBadge(routing);
  const dotColor =
    badge.tone === "success"
      ? "var(--status-success)"
      : badge.tone === "info"
        ? "var(--accent-info)"
        : "var(--status-danger)";

  return (
    <aside
      className="w-64 shrink-0 flex flex-col justify-between border-r p-4 select-none"
      style={{
        backgroundColor: "var(--bg-surface)",
        borderColor: "var(--border-subtle)",
      }}
    >
      <div className="space-y-5">
        <div className="flex items-center gap-3 px-1">
          <div
            className="w-9 h-9 rounded-xl flex items-center justify-center font-bold text-sm shadow-sm"
            style={{
              backgroundImage: "var(--spectrum-gradient)",
              color: "#FFFFFF",
            }}
          >
            С
          </div>
          <div>
            <div className="editorial-heading font-bold text-base leading-tight">Секретарь</div>
            <div className="text-[11px]" style={{ color: "var(--text-muted)" }}>
              Десктоп • ПК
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
                className="w-full flex items-center gap-3 px-3 py-2.5 text-sm font-medium theme-control cursor-pointer transition-colors text-left"
                style={{
                  backgroundColor: active ? "var(--bg-interactive)" : "transparent",
                  color: active ? "var(--text-primary)" : "var(--text-secondary)",
                  border: active ? "1px solid var(--border-strong)" : "1px solid transparent",
                }}
              >
                <Icon
                  size={17}
                  style={{ color: active ? "var(--accent-primary)" : "var(--text-muted)" }}
                />
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>
      </div>

      <div className="space-y-2.5 pt-4 border-t" style={{ borderColor: "var(--border-subtle)" }}>
        <div className="grid grid-cols-2 gap-1.5">
          <button
            type="button"
            onClick={onToggleCommandBar}
            className="flex items-center justify-center gap-1.5 px-2.5 py-2 text-xs border theme-control cursor-pointer hover:opacity-90"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
            title="Быстрая строка поверх окон"
          >
            <Command size={13} />
            <span>Строка</span>
          </button>

          <button
            type="button"
            onClick={onToggleFocusPill}
            className="flex items-center justify-center gap-1.5 px-2.5 py-2 text-xs border theme-control cursor-pointer hover:opacity-90"
            style={{
              backgroundColor: focusPillOpen ? "var(--bg-interactive)" : "var(--bg-elevated)",
              borderColor: focusPillOpen ? "var(--accent-primary)" : "var(--border-subtle)",
              color: focusPillOpen ? "var(--accent-primary)" : "var(--text-secondary)",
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
          className="w-full p-2.5 text-left border theme-control cursor-pointer hover:opacity-95"
          style={{
            backgroundColor: "var(--bg-elevated)",
            borderColor: "var(--border-subtle)",
          }}
          title="Нажмите, чтобы проверить локальный ПК-сервер и GCP"
        >
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              <span
                className="w-2.5 h-2.5 rounded-full shrink-0"
                style={{ backgroundColor: dotColor }}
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
