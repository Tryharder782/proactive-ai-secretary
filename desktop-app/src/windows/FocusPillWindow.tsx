import { Check, Clock, Maximize2, X } from "lucide-react";
import { useEffect, useState } from "react";
import { subscribeEvent, tauriApi } from "../lib/tauriBridge";
import type { TodayTaskItem } from "../types/api";

export function FocusPillWindow() {
  const [activeTask, setActiveTask] = useState<TodayTaskItem | null>(null);
  const [remainingText, setRemainingText] = useState<string>("--:--");
  const [busy, setBusy] = useState(false);

  const refreshActiveTask = async () => {
    try {
      const hasToken = await tauriApi.hasDeviceToken();
      if (!hasToken) {
        setActiveTask(null);
        return;
      }
      const res = await tauriApi.getTodayTasks();
      const inProgress = res.tasks.find((t) => t.status === "in_progress");
      const fallback = res.tasks.find(
        (t) => t.status === "pending" || t.status === "snoozed" || t.status === "delegated"
      );
      setActiveTask(inProgress ?? fallback ?? null);
    } catch {
      // silent retry on next tick
    }
  };

  useEffect(() => {
    document.documentElement.classList.add("window-transparent");
    document.body.classList.add("window-transparent");
    void refreshActiveTask();

    const u1 = subscribeEvent("tasks-updated", () => void refreshActiveTask());
    const u2 = subscribeEvent("tasks-background-tick", () => void refreshActiveTask());
    const poll = setInterval(() => void refreshActiveTask(), 30000);

    return () => {
      clearInterval(poll);
      void u1.then((fn) => fn());
      void u2.then((fn) => fn());
    };
  }, []);

  useEffect(() => {
    const updateClock = () => {
      if (!activeTask) {
        setRemainingText("Свободно");
        return;
      }
      const targetIso =
        activeTask.status === "in_progress" && activeTask.check_in_at_local_iso
          ? activeTask.check_in_at_local_iso
          : activeTask.scheduled_at_local_iso;
      const targetMs = Date.parse(targetIso);
      if (Number.isNaN(targetMs)) {
        setRemainingText(`${activeTask.duration_min}м`);
        return;
      }
      const diffSec = Math.round((targetMs - Date.now()) / 1000);
      const absSec = Math.abs(diffSec);
      const mins = Math.floor(absSec / 60);
      const secs = absSec % 60;
      const formatted = `${String(mins).padStart(2, "0")}:${String(secs).padStart(2, "0")}`;
      setRemainingText(diffSec < 0 ? `-${formatted}` : formatted);
    };

    updateClock();
    const timer = setInterval(updateClock, 1000);
    return () => clearInterval(timer);
  }, [activeTask]);

  const handleComplete = async () => {
    if (!activeTask) return;
    if (activeTask.deadline_local_iso) {
      await tauriApi.showMainWindow();
      return;
    }
    setBusy(true);
    try {
      await tauriApi.completeTask(activeTask.id);
      await refreshActiveTask();
    } finally {
      setBusy(false);
    }
  };

  const handleSnooze = async () => {
    if (!activeTask) return;
    setBusy(true);
    try {
      await tauriApi.snoozeTask(activeTask.id, 15, "Отложено из капсулы");
      await refreshActiveTask();
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="h-full w-full p-1.5 flex items-center">
      <div
        data-tauri-drag-region
        className="w-full h-full px-3.5 py-2 theme-card flex items-center justify-between gap-2.5 shadow-xl select-none"
        style={{ borderColor: "var(--border-strong)" }}
      >
        <div className="min-w-0 flex-1 pointer-events-none">
          <div className="flex items-center gap-1.5">
            <span
              className="w-2 h-2 rounded-full shrink-0"
              style={{
                backgroundColor:
                  activeTask?.status === "in_progress"
                    ? "var(--status-success)"
                    : "var(--accent-primary)",
              }}
            />
            <span className="text-xs font-semibold truncate">
              {activeTask ? activeTask.title : "Нет активной задачи"}
            </span>
          </div>
          <div className="text-[11px] time-value flex items-center gap-2" style={{ color: "var(--text-secondary)" }}>
            <span>{remainingText}</span>
            {activeTask?.status === "in_progress" && (
              <span style={{ color: "var(--accent-primary)" }}>• в работе</span>
            )}
          </div>
        </div>

        <div className="flex items-center gap-1 shrink-0">
          {activeTask && (
            <>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleComplete()}
                className="p-1.5 rounded-lg cursor-pointer disabled:opacity-50"
                style={{ backgroundColor: "var(--status-success)", color: "var(--on-success)" }}
                title={activeTask.deadline_local_iso ? "Подтвердить в главном окне" : "Готово"}
              >
                <Check size={13} />
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleSnooze()}
                className="p-1.5 rounded-lg border cursor-pointer disabled:opacity-50"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-secondary)",
                }}
                title="+15 минут"
              >
                <Clock size={13} />
              </button>
            </>
          )}
          <button
            type="button"
            onClick={() => void tauriApi.showMainWindow()}
            className="p-1.5 rounded-lg border cursor-pointer"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
            title="Открыть главное окно"
          >
            <Maximize2 size={13} />
          </button>
          <button
            type="button"
            onClick={() => void tauriApi.hideFocusPill()}
            className="p-1 rounded hover:opacity-80 cursor-pointer"
            style={{ color: "var(--text-muted)" }}
            title="Скрыть капсулу"
          >
            <X size={13} />
          </button>
        </div>
      </div>
    </div>
  );
}
