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
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4"
      style={{ backgroundColor: "rgba(0, 0, 0, 0.65)", backdropFilter: "blur(4px)" }}
    >
      <div
        className="w-full max-w-md p-5 theme-card space-y-4"
        style={{ borderColor: "var(--border-strong)" }}
      >
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div
              className="p-2 theme-control"
              style={{ backgroundColor: "var(--bg-elevated)", color: "var(--status-warning)" }}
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
            className="p-1.5 rounded hover:opacity-80 cursor-pointer"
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
              className="w-full px-3 py-2 text-sm border outline-none theme-control"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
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
              className="w-full px-3 py-2 text-sm border outline-none theme-control"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            />
          </div>
        </div>

        <div className="flex justify-end gap-2 pt-1">
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="px-3.5 py-2 text-sm border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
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
            className="px-4 py-2 text-sm font-semibold theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--status-success)",
              color: "var(--on-success)",
            }}
          >
            {busy ? "Сохранение…" : "Да, выполнено"}
          </button>
        </div>
      </div>
    </div>
  );
}
