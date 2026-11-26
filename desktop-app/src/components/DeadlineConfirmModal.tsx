import { AlertTriangle, X } from "lucide-react";
import { useState } from "react";
import { extractLocalTimeHHMM } from "../lib/taskOrganizer";
import type { TodayTaskItem } from "../types/api";

interface DeadlineConfirmModalProps {
  task: TodayTaskItem | null;
  busy?: boolean;
  onCancel: () => void;
  onConfirm: (actualDurationMin?: number, completionNote?: string) => void;
}

export function DeadlineConfirmModal({
  task,
  busy = false,
  onCancel,
  onConfirm,
}: DeadlineConfirmModalProps) {
  const [note, setNote] = useState("");
  const [actualMin, setActualMin] = useState("");

  if (!task) return null;

  const deadlineTime = task.deadline_local_iso
    ? `${task.deadline_local_iso.slice(0, 10)} ${extractLocalTimeHHMM(task.deadline_local_iso)}`
    : null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 glass-scrim">
      <div
        className="w-full max-w-md p-6 glass-panel-strong space-y-4"
        style={{ borderColor: "var(--glass-border-strong)" }}
      >
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-3">
            <div
              className="p-2.5 glass-elevated"
              style={{
                color: "var(--status-warning)",
                boxShadow: "0 0 18px color-mix(in srgb, var(--status-warning) 26%, transparent)",
              }}
            >
              <AlertTriangle size={20} />
            </div>
            <div>
              <h3 className="editorial-heading text-base font-semibold">
                Точно выполнено и сдано к дедлайну?
              </h3>
              <p className="text-xs mt-0.5" style={{ color: "var(--text-secondary)" }}>
                {task.title}
                {deadlineTime ? ` • Дедлайн: ${deadlineTime}` : ""}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onCancel}
            className="p-1.5 rounded-lg hover:bg-white/10 cursor-pointer"
            style={{ color: "var(--text-muted)" }}
            aria-label="Закрыть"
          >
            <X size={18} />
          </button>
        </div>

        <div className="space-y-3">
          <div>
            <label className="block text-xs mb-1" style={{ color: "var(--text-secondary)" }}>
              Фактически заняло (минут, необязательно)
            </label>
            <input
              type="number"
              min={1}
              max={480}
              value={actualMin}
              onChange={(e) => setActualMin(e.target.value)}
              placeholder={`По плану: ${task.duration_min} мин`}
              className="w-full px-3 py-2 text-sm glass-input time-value"
            />
          </div>
          <div>
            <label className="block text-xs mb-1" style={{ color: "var(--text-secondary)" }}>
              Комментарий / отчёт о сдаче (необязательно)
            </label>
            <input
              type="text"
              maxLength={500}
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="Например: загрузил PDF на Moodle"
              className="w-full px-3 py-2 text-sm glass-input"
            />
          </div>
        </div>

        <div className="flex justify-end gap-2 pt-1">
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="px-3.5 py-2 text-sm glass-btn-secondary cursor-pointer disabled:opacity-50"
          >
            Ещё нет
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => {
              const parsedMin = actualMin.trim() ? Number(actualMin.trim()) : undefined;
              onConfirm(
                parsedMin && parsedMin >= 1 && parsedMin <= 480 ? Math.round(parsedMin) : undefined,
                note.trim() || undefined
              );
            }}
            className="px-4 py-2 text-sm font-semibold glass-btn-success cursor-pointer disabled:opacity-50"
          >
            {busy ? "Сохранение…" : "Да, выполнено"}
          </button>
        </div>
      </div>
    </div>
  );
}
