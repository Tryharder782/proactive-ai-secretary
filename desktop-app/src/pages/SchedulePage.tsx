import {
  Calendar,
  CheckCircle2,
  Clock,
  Edit3,
  ListChecks,
  Play,
  RefreshCw,
  Search,
  Trash2,
  X,
} from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { DeadlineConfirmModal } from "../components/DeadlineConfirmModal";
import {
  buildWeekColumns,
  extractLocalDateKey,
  extractLocalTimeHHMM,
  filterOverviewTasksByTab,
  formatCategoryLabel,
  formatCheckInBadge,
  formatStatusLabel,
  groupPlanTasksBySections,
  isActiveTaskStatus,
  isoMinutesFromMidnight,
  requiresDeadlineConfirmation,
  type OverviewTab,
} from "../lib/taskOrganizer";
import { tauriApi } from "../lib/tauriBridge";
import type {
  EscalationLevel,
  OverviewTaskItem,
  RecurringAnchorItem,
  SchedulePlanResponse,
  TaskCategory,
  TasksOverviewResponse,
} from "../types/api";

interface SchedulePageProps {
  hasToken: boolean;
  refreshTrigger: number;
}

const TIMELINE_START_HOUR = 7;
const TIMELINE_END_HOUR = 24;
const HOUR_HEIGHT_PX = 46;

export function SchedulePage({ hasToken, refreshTrigger }: SchedulePageProps) {
  const [viewMode, setViewMode] = useState<"timeline" | "list">("timeline");
  const [listTab, setListTab] = useState<OverviewTab>("plan");
  const [selectedDateKey, setSelectedDateKey] = useState<string>("all");
  const [overview, setOverview] = useState<TasksOverviewResponse | null>(null);
  const [anchors, setAnchors] = useState<RecurringAnchorItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [busyTaskId, setBusyTaskId] = useState<string | null>(null);
  const [confirmTask, setConfirmTask] = useState<OverviewTaskItem | null>(null);
  const [editingTask, setEditingTask] = useState<OverviewTaskItem | null>(null);

  // Edit form state
  const [editTitle, setEditTitle] = useState("");
  const [editDateTime, setEditDateTime] = useState("");
  const [editDuration, setEditDuration] = useState(45);
  const [editCategory, setEditCategory] = useState<TaskCategory>("project");
  const [editEscalation, setEditEscalation] = useState<EscalationLevel>("soft_push");
  const [editRecurrence, setEditRecurrence] = useState("");

  // Smart slot planner
  const [plannerOpen, setPlannerOpen] = useState(false);
  const [planTitle, setPlanTitle] = useState("");
  const [planCategory, setPlanCategory] = useState<TaskCategory>("project");
  const [planDuration, setPlanDuration] = useState("");
  const [planResult, setPlanResult] = useState<SchedulePlanResponse | null>(null);
  const [planLoading, setPlanLoading] = useState(false);

  const loadSchedule = async () => {
    if (!hasToken) return;
    setLoading(true);
    setError(null);
    try {
      const [ov, anc] = await Promise.all([
        tauriApi.getTasksOverview(7, 7),
        tauriApi.getScheduleAnchors(),
      ]);
      setOverview(ov);
      setAnchors(anc);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadSchedule();
  }, [hasToken, refreshTrigger]);

  const weekColumns = useMemo(
    () => buildWeekColumns(overview?.generated_at_local_iso),
    [overview?.generated_at_local_iso]
  );

  const todayDateKey = weekColumns[0]?.dateKey ?? new Date().toISOString().slice(0, 10);

  const openEditor = (task: OverviewTaskItem) => {
    setEditingTask(task);
    setEditTitle(task.title);
    setEditDateTime(task.scheduled_at_local_iso.slice(0, 16));
    setEditDuration(task.duration_min);
    setEditCategory(task.category);
    setEditEscalation(task.escalation_level);
    setEditRecurrence(task.recurrence_rule ?? "");
  };

  const handleSaveEdit = async () => {
    if (!editingTask) return;
    setBusyTaskId(editingTask.id);
    setError(null);
    try {
      const patch: Record<string, unknown> = {
        title: editTitle.trim(),
        duration_min: Math.max(1, Math.min(240, Number(editDuration) || 45)),
        category: editCategory,
        escalation_level: editEscalation,
      };
      if (editDateTime.trim()) {
        patch.scheduled_at_iso = editDateTime.trim();
      }
      if (editRecurrence.trim()) {
        patch.recurrence_rule = editRecurrence.trim();
      }
      await tauriApi.updateTask(editingTask.id, patch);
      setEditingTask(null);
      await loadSchedule();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyTaskId(null);
    }
  };

  const handleStart = async (task: OverviewTaskItem) => {
    setBusyTaskId(task.id);
    setError(null);
    try {
      await tauriApi.startTask(task.id);
      await loadSchedule();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyTaskId(null);
    }
  };

  const handleSnooze = async (task: OverviewTaskItem, mins = 15) => {
    setBusyTaskId(task.id);
    setError(null);
    try {
      await tauriApi.snoozeTask(task.id, mins, "Перенос из календаря ПК");
      await loadSchedule();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyTaskId(null);
    }
  };

  const handleCompleteClick = async (task: OverviewTaskItem) => {
    if (requiresDeadlineConfirmation(task)) {
      setConfirmTask(task);
      return;
    }
    setBusyTaskId(task.id);
    setError(null);
    try {
      await tauriApi.completeTask(task.id);
      await loadSchedule();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyTaskId(null);
    }
  };

  const handleCancel = async (task: OverviewTaskItem) => {
    setBusyTaskId(task.id);
    setError(null);
    try {
      await tauriApi.cancelTask(task.id, "Отменено на ПК");
      setEditingTask(null);
      await loadSchedule();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusyTaskId(null);
    }
  };

  const handlePlanQuery = async () => {
    setPlanLoading(true);
    setError(null);
    try {
      const res = await tauriApi.getSchedulePlan({
        title: planTitle.trim() || undefined,
        category: planCategory,
        durationMin: planDuration.trim() ? Number(planDuration.trim()) : undefined,
      });
      setPlanResult(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setPlanLoading(false);
    }
  };

  const tabTasks = useMemo(() => {
    const all = overview?.tasks ?? [];
    const byTab = filterOverviewTasksByTab(all, listTab);
    if (selectedDateKey === "all") return byTab;
    return byTab.filter((t) => extractLocalDateKey(t.scheduled_at_local_iso) === selectedDateKey);
  }, [overview?.tasks, listTab, selectedDateKey]);

  const planSections = useMemo(
    () => groupPlanTasksBySections(tabTasks, todayDateKey),
    [tabTasks, todayDateKey]
  );

  const activeTimelineTasksByDay = useMemo(() => {
    const map = new Map<string, OverviewTaskItem[]>();
    for (const col of weekColumns) map.set(col.dateKey, []);
    for (const task of overview?.tasks ?? []) {
      if (!isActiveTaskStatus(task.status)) continue;
      const key = extractLocalDateKey(task.scheduled_at_local_iso);
      if (map.has(key)) {
        map.get(key)!.push(task);
      }
    }
    return map;
  }, [overview?.tasks, weekColumns]);

  const categoryColor = (cat: TaskCategory) => {
    switch (cat) {
      case "study_exam":
        return "var(--status-danger)";
      case "study_routine":
        return "var(--accent-secondary)";
      case "project":
        return "var(--accent-primary)";
      case "life":
        return "var(--status-success)";
    }
  };

  const renderTaskCard = (task: OverviewTaskItem) => {
    const checkInBadge = formatCheckInBadge(task);
    const busy = busyTaskId === task.id;
    const isActive = isActiveTaskStatus(task.status);

    return (
      <div
        key={task.id}
        className="p-3.5 theme-card flex flex-wrap items-center justify-between gap-3"
      >
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span
              className="w-2 h-2 rounded-full shrink-0"
              style={{ backgroundColor: categoryColor(task.category) }}
            />
            <span className="font-medium text-sm truncate">{task.title}</span>
            <span
              className="px-2 py-0.5 text-[11px] theme-chip border"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-secondary)",
              }}
            >
              {formatCategoryLabel(task.category)}
            </span>
            {checkInBadge && (
              <span
                className="px-2 py-0.5 text-[11px] font-medium theme-chip time-value"
                style={{
                  backgroundColor: "var(--bg-interactive)",
                  color: "var(--accent-primary)",
                }}
              >
                {checkInBadge}
              </span>
            )}
            {task.homework_ready && (
              <span
                className="px-2 py-0.5 text-[11px] theme-chip"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  color: "var(--status-success)",
                }}
              >
                Черновик готов
              </span>
            )}
          </div>

          <div
            className="text-xs time-value flex flex-wrap items-center gap-2.5"
            style={{ color: "var(--text-muted)" }}
          >
            <span>
              {extractLocalDateKey(task.scheduled_at_local_iso)}{" "}
              {extractLocalTimeHHMM(task.scheduled_at_local_iso)} • {task.duration_min} мин
            </span>
            <span>• {formatStatusLabel(task.status)}</span>
            {task.deadline_local_iso && (
              <span style={{ color: "var(--status-warning)" }}>
                • Дедлайн {extractLocalDateKey(task.deadline_local_iso)}{" "}
                {extractLocalTimeHHMM(task.deadline_local_iso)}
              </span>
            )}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {isActive && task.status !== "in_progress" && (
            <button
              type="button"
              disabled={busy}
              onClick={() => void handleStart(task)}
              className="inline-flex items-center gap-1 px-2.5 py-1.5 text-xs font-medium theme-control cursor-pointer disabled:opacity-50"
              style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
            >
              <Play size={12} />
              <span>Начал</span>
            </button>
          )}
          {isActive && (
            <>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleCompleteClick(task)}
                className="inline-flex items-center gap-1 px-2.5 py-1.5 text-xs font-medium theme-control cursor-pointer disabled:opacity-50"
                style={{ backgroundColor: "var(--status-success)", color: "var(--on-success)" }}
              >
                <CheckCircle2 size={12} />
                <span>Готово</span>
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleSnooze(task, 15)}
                className="px-2.5 py-1.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-secondary)",
                }}
              >
                +15м
              </button>
            </>
          )}
          {!isActive && task.status === "failed_abandoned" && (
            <button
              type="button"
              disabled={busy}
              onClick={() => void handleCompleteClick(task)}
              className="px-2.5 py-1.5 text-xs border theme-control cursor-pointer"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--status-success)",
                color: "var(--status-success)",
              }}
            >
              Засчитать выполненной
            </button>
          )}
          <button
            type="button"
            onClick={() => openEditor(task)}
            className="p-1.5 border theme-control cursor-pointer"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
            title="Редактировать задачу"
          >
            <Edit3 size={13} />
          </button>
        </div>
      </div>
    );
  };

  return (
    <div className="max-w-7xl mx-auto p-6 space-y-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="editorial-heading text-2xl font-bold">План и неделя</h1>
          <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
            Визуальный таймлайн недели, регулярные якоря ({anchors.length}) и умный подбор слотов
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div
            className="inline-flex p-0.5 border theme-control"
            style={{ backgroundColor: "var(--bg-surface)", borderColor: "var(--border-subtle)" }}
          >
            <button
              type="button"
              onClick={() => setViewMode("timeline")}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium theme-control cursor-pointer"
              style={{
                backgroundColor: viewMode === "timeline" ? "var(--accent-primary)" : "transparent",
                color: viewMode === "timeline" ? "var(--on-accent)" : "var(--text-secondary)",
              }}
            >
              <Calendar size={14} />
              <span>Неделя (Timeline)</span>
            </button>
            <button
              type="button"
              onClick={() => setViewMode("list")}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium theme-control cursor-pointer"
              style={{
                backgroundColor: viewMode === "list" ? "var(--accent-primary)" : "transparent",
                color: viewMode === "list" ? "var(--on-accent)" : "var(--text-secondary)",
              }}
            >
              <ListChecks size={14} />
              <span>Список</span>
            </button>
          </div>

          <button
            type="button"
            onClick={() => setPlannerOpen((v) => !v)}
            className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium border theme-control cursor-pointer"
            style={{
              backgroundColor: plannerOpen ? "var(--bg-interactive)" : "var(--bg-surface)",
              borderColor: plannerOpen ? "var(--accent-primary)" : "var(--border-subtle)",
              color: plannerOpen ? "var(--accent-primary)" : "var(--text-secondary)",
            }}
          >
            <Search size={14} />
            <span>Найти свободный слот</span>
          </button>

          <button
            type="button"
            disabled={loading || !hasToken}
            onClick={() => void loadSchedule()}
            className="inline-flex items-center gap-1.5 px-3 py-2 text-xs border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-surface)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <RefreshCw size={14} className={loading ? "animate-spin" : ""} />
            <span>Обновить</span>
          </button>
        </div>
      </header>

      {error && (
        <div
          className="p-3 text-xs theme-card"
          style={{ borderColor: "var(--status-danger)", color: "var(--status-danger)" }}
        >
          {error}
        </div>
      )}

      {plannerOpen && (
        <section className="p-4 theme-card space-y-3">
          <div className="text-sm font-semibold">Умный поиск свободного окна (0 токенов)</div>
          <div className="grid grid-cols-1 md:grid-cols-4 gap-2.5">
            <input
              type="text"
              value={planTitle}
              onChange={(e) => setPlanTitle(e.target.value)}
              placeholder="Название дела (для оценки длительности)"
              className="md:col-span-2 px-3 py-2 text-xs border outline-none theme-control"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            />
            <select
              value={planCategory}
              onChange={(e) => setPlanCategory(e.target.value as TaskCategory)}
              className="px-3 py-2 text-xs border outline-none theme-control"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            >
              <option value="project">Проект / Фриланс</option>
              <option value="study_routine">Учёба (рутина)</option>
              <option value="study_exam">Экзамен</option>
              <option value="life">Жизнь / зал</option>
            </select>
            <div className="flex gap-2">
              <input
                type="number"
                min={5}
                max={240}
                value={planDuration}
                onChange={(e) => setPlanDuration(e.target.value)}
                placeholder="Мин (авто)"
                className="w-24 px-2.5 py-2 text-xs border outline-none theme-control"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-primary)",
                }}
              />
              <button
                type="button"
                disabled={planLoading || !hasToken}
                onClick={() => void handlePlanQuery()}
                className="flex-1 px-3 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
                style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
              >
                {planLoading ? "Поиск…" : "Подобрать"}
              </button>
            </div>
          </div>

          {planResult && (
            <div className="pt-2 space-y-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
              <div className="text-xs flex flex-wrap gap-3" style={{ color: "var(--text-secondary)" }}>
                <span>
                  Оценка: <strong className="time-value">{planResult.estimated_duration_min} мин</strong> (
                  {planResult.duration_source})
                </span>
                <span>Сон: {planResult.sleep_window}</span>
                {planResult.sleep_window_conflict && (
                  <span style={{ color: "var(--status-danger)" }}>Конфликт с окном сна!</span>
                )}
              </div>
              {planResult.recommended_slots.length > 0 && (
                <div className="grid grid-cols-1 md:grid-cols-3 gap-2">
                  {planResult.recommended_slots.map((slot, idx) => (
                    <div
                      key={idx}
                      className="p-2.5 border theme-elevated text-xs space-y-0.5"
                    >
                      <div className="font-semibold time-value" style={{ color: "var(--accent-primary)" }}>
                        {extractLocalDateKey(slot.start_iso)} •{" "}
                        {extractLocalTimeHHMM(slot.start_iso)}–{extractLocalTimeHHMM(slot.end_iso)}
                      </div>
                      <div style={{ color: "var(--text-secondary)" }}>{slot.note}</div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </section>
      )}

      {viewMode === "timeline" ? (
        <section className="theme-card overflow-hidden">
          <div
            className="grid grid-cols-[56px_repeat(7,minmax(125px,1fr))] border-b text-xs font-semibold"
            style={{ backgroundColor: "var(--bg-elevated)", borderColor: "var(--border-subtle)" }}
          >
            <div className="p-2.5 text-center" style={{ color: "var(--text-muted)" }}>
              Время
            </div>
            {weekColumns.map((col) => (
              <div
                key={col.dateKey}
                className="p-2.5 border-l text-center"
                style={{
                  borderColor: "var(--border-subtle)",
                  color: col.isToday ? "var(--accent-primary)" : "var(--text-primary)",
                }}
              >
                <div>{col.weekdayShort}</div>
                <div className="text-[11px] font-normal time-value" style={{ color: "var(--text-muted)" }}>
                  {col.dateKey.slice(5)}
                </div>
              </div>
            ))}
          </div>

          <div className="overflow-x-auto">
            <div
              className="grid grid-cols-[56px_repeat(7,minmax(125px,1fr))] relative"
              style={{ height: `${(TIMELINE_END_HOUR - TIMELINE_START_HOUR) * HOUR_HEIGHT_PX}px` }}
            >
              {/* Left time ruler */}
              <div className="relative border-r" style={{ borderColor: "var(--border-subtle)" }}>
                {Array.from(
                  { length: TIMELINE_END_HOUR - TIMELINE_START_HOUR },
                  (_, i) => TIMELINE_START_HOUR + i
                ).map((h) => (
                  <div
                    key={h}
                    className="absolute left-0 right-0 px-1.5 text-[11px] time-value border-t"
                    style={{
                      top: `${(h - TIMELINE_START_HOUR) * HOUR_HEIGHT_PX}px`,
                      height: `${HOUR_HEIGHT_PX}px`,
                      borderColor: "var(--border-subtle)",
                      color: h < 8 ? "var(--status-warning)" : "var(--text-muted)",
                    }}
                  >
                    {String(h).padStart(2, "0")}:00
                  </div>
                ))}
              </div>

              {/* 7 day columns */}
              {weekColumns.map((col) => {
                const dayTasks = activeTimelineTasksByDay.get(col.dateKey) ?? [];
                return (
                  <div
                    key={col.dateKey}
                    className="relative border-l"
                    style={{
                      borderColor: "var(--border-subtle)",
                      backgroundColor: col.isToday ? "rgba(96, 165, 250, 0.03)" : "transparent",
                    }}
                  >
                    {/* Sleep zone 07:00-08:00 subtle tint */}
                    <div
                      className="absolute left-0 right-0 top-0 pointer-events-none opacity-25"
                      style={{
                        height: `${HOUR_HEIGHT_PX}px`,
                        backgroundColor: "var(--bg-interactive)",
                      }}
                    />

                    {/* Hour grid lines */}
                    {Array.from(
                      { length: TIMELINE_END_HOUR - TIMELINE_START_HOUR },
                      (_, i) => TIMELINE_START_HOUR + i
                    ).map((h) => (
                      <div
                        key={h}
                        className="absolute left-0 right-0 border-t pointer-events-none"
                        style={{
                          top: `${(h - TIMELINE_START_HOUR) * HOUR_HEIGHT_PX}px`,
                          borderColor: "var(--border-subtle)",
                          opacity: 0.45,
                        }}
                      />
                    ))}

                    {/* Task blocks */}
                    {dayTasks.map((task) => {
                      const startMin = isoMinutesFromMidnight(task.scheduled_at_local_iso);
                      const clampedStart = Math.max(TIMELINE_START_HOUR * 60, startMin);
                      const topPx =
                        ((clampedStart - TIMELINE_START_HOUR * 60) / 60) * HOUR_HEIGHT_PX;
                      const heightPx = Math.max(
                        28,
                        (task.duration_min / 60) * HOUR_HEIGHT_PX
                      );
                      const checkInBadge = formatCheckInBadge(task);

                      return (
                        <button
                          key={task.id}
                          type="button"
                          onClick={() => openEditor(task)}
                          className="absolute left-1 right-1 px-2 py-1 text-left rounded-lg border overflow-hidden cursor-pointer hover:brightness-110 transition-all"
                          style={{
                            top: `${topPx}px`,
                            height: `${heightPx}px`,
                            backgroundColor: "var(--bg-elevated)",
                            borderColor: categoryColor(task.category),
                            borderLeftWidth: "3px",
                          }}
                          title={`${task.title} (${extractLocalTimeHHMM(task.scheduled_at_local_iso)}, ${task.duration_min} мин)`}
                        >
                          <div className="text-[11px] font-semibold truncate">
                            {task.title}
                          </div>
                          <div
                            className="text-[10px] time-value truncate"
                            style={{ color: "var(--text-secondary)" }}
                          >
                            {extractLocalTimeHHMM(task.scheduled_at_local_iso)} • {task.duration_min}м
                            {checkInBadge ? ` • ${checkInBadge}` : ""}
                          </div>
                        </button>
                      );
                    })}
                  </div>
                );
              })}
            </div>
          </div>
        </section>
      ) : (
        <section className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div
              className="inline-flex p-0.5 border theme-control"
              style={{ backgroundColor: "var(--bg-surface)", borderColor: "var(--border-subtle)" }}
            >
              {(
                [
                  { id: "plan", label: "План" },
                  { id: "done", label: "Готово" },
                  { id: "missed", label: "Пропущено" },
                ] as const
              ).map((t) => (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setListTab(t.id)}
                  className="px-3.5 py-1.5 text-xs font-medium theme-control cursor-pointer"
                  style={{
                    backgroundColor: listTab === t.id ? "var(--accent-primary)" : "transparent",
                    color: listTab === t.id ? "var(--on-accent)" : "var(--text-secondary)",
                  }}
                >
                  {t.label}
                </button>
              ))}
            </div>

            <div className="flex flex-wrap gap-1.5">
              <button
                type="button"
                onClick={() => setSelectedDateKey("all")}
                className="px-2.5 py-1 text-xs border theme-chip cursor-pointer"
                style={{
                  backgroundColor:
                    selectedDateKey === "all" ? "var(--bg-interactive)" : "var(--bg-surface)",
                  borderColor:
                    selectedDateKey === "all" ? "var(--accent-primary)" : "var(--border-subtle)",
                  color:
                    selectedDateKey === "all" ? "var(--accent-primary)" : "var(--text-secondary)",
                }}
              >
                Все 7 дней
              </button>
              {weekColumns.map((col) => (
                <button
                  key={col.dateKey}
                  type="button"
                  onClick={() => setSelectedDateKey(col.dateKey)}
                  className="px-2.5 py-1 text-xs border theme-chip cursor-pointer time-value"
                  style={{
                    backgroundColor:
                      selectedDateKey === col.dateKey
                        ? "var(--bg-interactive)"
                        : "var(--bg-surface)",
                    borderColor:
                      selectedDateKey === col.dateKey
                        ? "var(--accent-primary)"
                        : "var(--border-subtle)",
                    color:
                      selectedDateKey === col.dateKey
                        ? "var(--accent-primary)"
                        : "var(--text-secondary)",
                  }}
                >
                  {col.weekdayShort} {col.dayNumber}
                </button>
              ))}
            </div>
          </div>

          {listTab === "plan" ? (
            <div className="space-y-5">
              {planSections.activeNow.length > 0 && (
                <div className="space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider" style={{ color: "var(--accent-primary)" }}>
                    Активные сейчас
                  </div>
                  <div className="space-y-2">{planSections.activeNow.map(renderTaskCard)}</div>
                </div>
              )}

              {planSections.todayUpcoming.length > 0 && (
                <div className="space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider" style={{ color: "var(--text-muted)" }}>
                    Сегодня и текущие
                  </div>
                  <div className="space-y-2">{planSections.todayUpcoming.map(renderTaskCard)}</div>
                </div>
              )}

              {planSections.laterDays.map((day) => (
                <div key={day.dateKey} className="space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider" style={{ color: "var(--text-muted)" }}>
                    Предстоит — {day.label}
                  </div>
                  <div className="space-y-2">{day.items.map(renderTaskCard)}</div>
                </div>
              ))}

              {tabTasks.length === 0 && (
                <div className="p-6 text-center text-sm theme-card" style={{ color: "var(--text-muted)" }}>
                  Активных задач в выбранном диапазоне нет.
                </div>
              )}
            </div>
          ) : (
            <div className="space-y-2">
              {tabTasks.length === 0 ? (
                <div className="p-6 text-center text-sm theme-card" style={{ color: "var(--text-muted)" }}>
                  Список пуст.
                </div>
              ) : (
                tabTasks.map(renderTaskCard)
              )}
            </div>
          )}
        </section>
      )}

      {/* Task Editor Modal */}
      {editingTask && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center p-4"
          style={{ backgroundColor: "rgba(0, 0, 0, 0.65)", backdropFilter: "blur(4px)" }}
        >
          <div
            className="w-full max-w-lg p-5 theme-card space-y-4"
            style={{ borderColor: "var(--border-strong)" }}
          >
            <div className="flex items-center justify-between gap-2">
              <h3 className="editorial-heading text-base font-bold">Редактирование задачи</h3>
              <button
                type="button"
                onClick={() => setEditingTask(null)}
                className="p-1.5 rounded cursor-pointer"
                style={{ color: "var(--text-muted)" }}
              >
                <X size={18} />
              </button>
            </div>

            <div className="space-y-3 text-xs">
              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Название
                </label>
                <input
                  type="text"
                  value={editTitle}
                  onChange={(e) => setEditTitle(e.target.value)}
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                    Время начала
                  </label>
                  <input
                    type="datetime-local"
                    value={editDateTime}
                    onChange={(e) => setEditDateTime(e.target.value)}
                    className="w-full px-3 py-2 text-xs border outline-none theme-control time-value"
                    style={{
                      backgroundColor: "var(--bg-elevated)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-primary)",
                    }}
                  />
                </div>
                <div>
                  <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                    Длительность (мин)
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={240}
                    value={editDuration}
                    onChange={(e) => setEditDuration(Number(e.target.value))}
                    className="w-full px-3 py-2 text-xs border outline-none theme-control time-value"
                    style={{
                      backgroundColor: "var(--bg-elevated)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-primary)",
                    }}
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                    Категория
                  </label>
                  <select
                    value={editCategory}
                    onChange={(e) => setEditCategory(e.target.value as TaskCategory)}
                    className="w-full px-3 py-2 text-xs border outline-none theme-control"
                    style={{
                      backgroundColor: "var(--bg-elevated)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-primary)",
                    }}
                  >
                    <option value="project">Проект</option>
                    <option value="study_routine">Учёба (рутина)</option>
                    <option value="study_exam">Экзамен</option>
                    <option value="life">Жизнь</option>
                  </select>
                </div>

                <div>
                  <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                    Уровень напоминания
                  </label>
                  <select
                    value={editEscalation}
                    onChange={(e) => setEditEscalation(e.target.value as EscalationLevel)}
                    className="w-full px-3 py-2 text-xs border outline-none theme-control"
                    style={{
                      backgroundColor: "var(--bg-elevated)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-primary)",
                    }}
                  >
                    <option value="soft_push">Мягко (soft_push)</option>
                    <option value="voice_nag">Голос (voice_nag)</option>
                    <option value="fullscreen_lock">Жёсткий замок (fullscreen_lock)</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Повтор (daily, weekdays, mon,wed,fri — необязательно)
                </label>
                <input
                  type="text"
                  value={editRecurrence}
                  onChange={(e) => setEditRecurrence(e.target.value)}
                  placeholder="Например: mon,wed"
                  className="w-full px-3 py-2 text-xs border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
              <div className="flex items-center gap-1.5">
                {isActiveTaskStatus(editingTask.status) && (
                  <>
                    <button
                      type="button"
                      onClick={() => void handleSnooze(editingTask, 15).then(() => setEditingTask(null))}
                      className="inline-flex items-center gap-1 px-2.5 py-1.5 text-xs border theme-control cursor-pointer"
                      style={{
                        backgroundColor: "var(--bg-elevated)",
                        borderColor: "var(--border-subtle)",
                        color: "var(--text-secondary)",
                      }}
                    >
                      <Clock size={12} />
                      <span>+15м</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleCancel(editingTask)}
                      className="inline-flex items-center gap-1 px-2.5 py-1.5 text-xs border theme-control cursor-pointer"
                      style={{
                        backgroundColor: "var(--bg-elevated)",
                        borderColor: "var(--status-danger)",
                        color: "var(--status-danger)",
                      }}
                    >
                      <Trash2 size={12} />
                      <span>Отменить</span>
                    </button>
                  </>
                )}
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setEditingTask(null)}
                  className="px-3 py-2 text-xs border theme-control cursor-pointer"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-secondary)",
                  }}
                >
                  Закрыть
                </button>
                <button
                  type="button"
                  disabled={busyTaskId === editingTask.id}
                  onClick={() => void handleSaveEdit()}
                  className="px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
                  style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
                >
                  Сохранить
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      <DeadlineConfirmModal
        task={confirmTask}
        busy={Boolean(confirmTask && busyTaskId === confirmTask.id)}
        onCancel={() => setConfirmTask(null)}
        onConfirm={async (actualMin, note) => {
          if (!confirmTask) return;
          setBusyTaskId(confirmTask.id);
          try {
            await tauriApi.completeTask(confirmTask.id, actualMin, note);
            setConfirmTask(null);
            await loadSchedule();
          } finally {
            setBusyTaskId(null);
          }
        }}
      />
    </div>
  );
}
