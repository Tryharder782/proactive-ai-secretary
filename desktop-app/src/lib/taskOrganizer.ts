import type { OverviewTaskItem, TaskCategory, TaskStatus, TodayTaskItem } from "../types/api";

export type OverviewTab = "plan" | "done" | "missed";

export interface DayColumn {
  dateKey: string;
  weekdayShort: string;
  dayNumber: string;
  fullLabel: string;
  isToday: boolean;
}

const WEEKDAY_RU = ["Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"];
const MONTH_RU = [
  "янв",
  "фев",
  "мар",
  "апр",
  "май",
  "июн",
  "июл",
  "авг",
  "сен",
  "окт",
  "ноя",
  "дек",
];

export function extractLocalDateKey(iso: string | null | undefined): string {
  if (!iso || iso.length < 10) return "";
  return iso.slice(0, 10);
}

export function extractLocalTimeHHMM(iso: string | null | undefined): string {
  if (!iso) return "--:--";
  const tIdx = iso.indexOf("T");
  if (tIdx >= 0 && iso.length >= tIdx + 6) {
    return iso.slice(tIdx + 1, tIdx + 6);
  }
  return "--:--";
}

export function isoMinutesFromMidnight(iso: string | null | undefined): number {
  const hhmm = extractLocalTimeHHMM(iso);
  const [hStr, mStr] = hhmm.split(":");
  const h = Number(hStr);
  const m = Number(mStr);
  if (Number.isNaN(h) || Number.isNaN(m)) return 0;
  return Math.max(0, Math.min(24 * 60, h * 60 + m));
}

export function buildWeekColumns(referenceIso?: string | null): DayColumn[] {
  const baseDateKey = extractLocalDateKey(referenceIso) || new Date().toISOString().slice(0, 10);
  const [y, m, d] = baseDateKey.split("-").map(Number);
  const start = new Date(Date.UTC(y, (m || 1) - 1, d || 1));
  const cols: DayColumn[] = [];
  for (let i = 0; i < 7; i++) {
    const cur = new Date(start.getTime() + i * 86_400_000);
    const yyyy = cur.getUTCFullYear();
    const mm = String(cur.getUTCMonth() + 1).padStart(2, "0");
    const dd = String(cur.getUTCDate()).padStart(2, "0");
    const key = `${yyyy}-${mm}-${dd}`;
    const wd = WEEKDAY_RU[cur.getUTCDay()];
    const mon = MONTH_RU[cur.getUTCMonth()];
    cols.push({
      dateKey: key,
      weekdayShort: wd,
      dayNumber: dd,
      fullLabel: i === 0 ? `Сегодня, ${Number(dd)} ${mon}` : `${wd}, ${Number(dd)} ${mon}`,
      isToday: i === 0,
    });
  }
  return cols;
}

export function isActiveTaskStatus(status: TaskStatus): boolean {
  return (
    status === "pending" ||
    status === "in_progress" ||
    status === "snoozed" ||
    status === "delegated"
  );
}

export function isMissedTaskStatus(status: TaskStatus): boolean {
  return status === "failed_abandoned" || status === "cancelled";
}

export function filterOverviewTasksByTab(
  tasks: OverviewTaskItem[],
  tab: OverviewTab
): OverviewTaskItem[] {
  if (tab === "plan") {
    return tasks.filter((t) => isActiveTaskStatus(t.status));
  }
  if (tab === "done") {
    return tasks.filter((t) => t.status === "completed");
  }
  return tasks.filter((t) => isMissedTaskStatus(t.status));
}

export function formatCheckInBadge(task: Pick<TodayTaskItem, "status" | "check_in_at_local_iso">): string | null {
  if (task.status !== "in_progress" || !task.check_in_at_local_iso) {
    return null;
  }
  return `Проверка ${extractLocalTimeHHMM(task.check_in_at_local_iso)}`;
}

export function requiresDeadlineConfirmation(task: Pick<TodayTaskItem, "deadline_local_iso">): boolean {
  return Boolean(task.deadline_local_iso && task.deadline_local_iso.trim().length > 0);
}

export function formatCategoryLabel(category: TaskCategory): string {
  switch (category) {
    case "study_exam":
      return "Экзамен";
    case "study_routine":
      return "Учёба";
    case "project":
      return "Проект";
    case "life":
      return "Жизнь";
  }
}

export function formatStatusLabel(status: TaskStatus): string {
  switch (status) {
    case "pending":
      return "Ожидает";
    case "in_progress":
      return "В работе";
    case "snoozed":
      return "Перенесено";
    case "delegated":
      return "Черновик ИИ";
    case "completed":
      return "Выполнено";
    case "cancelled":
      return "Отменено";
    case "failed_abandoned":
      return "Пропущено";
  }
}

export function groupPlanTasksBySections(
  tasks: OverviewTaskItem[],
  todayDateKey: string
): {
  activeNow: OverviewTaskItem[];
  todayUpcoming: OverviewTaskItem[];
  laterDays: Array<{ dateKey: string; label: string; items: OverviewTaskItem[] }>;
} {
  const activeOnly = tasks
    .filter((t) => isActiveTaskStatus(t.status))
    .sort((a, b) => a.scheduled_at_local_iso.localeCompare(b.scheduled_at_local_iso));

  const activeNow = activeOnly.filter((t) => t.status === "in_progress");
  const todayUpcoming = activeOnly.filter(
    (t) => t.status !== "in_progress" && extractLocalDateKey(t.scheduled_at_local_iso) <= todayDateKey
  );

  const byDay = new Map<string, OverviewTaskItem[]>();
  for (const t of activeOnly) {
    if (t.status === "in_progress") continue;
    const key = extractLocalDateKey(t.scheduled_at_local_iso);
    if (key > todayDateKey) {
      const list = byDay.get(key) ?? [];
      list.push(t);
      byDay.set(key, list);
    }
  }

  const laterDays = Array.from(byDay.entries())
    .sort(([k1], [k2]) => k1.localeCompare(k2))
    .map(([dateKey, items]) => {
      const [y, m, d] = dateKey.split("-").map(Number);
      const dt = new Date(Date.UTC(y, (m || 1) - 1, d || 1));
      const label = `${WEEKDAY_RU[dt.getUTCDay()]}, ${Number(d)} ${MONTH_RU[dt.getUTCMonth()]}`;
      return { dateKey, label, items };
    });

  return { activeNow, todayUpcoming, laterDays };
}

export function parseTimeWindowMinutes(windowStr: string): { startMin: number; endMin: number } | null {
  const match = windowStr.match(/(\d{1,2}):(\d{2})\s*[-–]\s*(\d{1,2}):(\d{2})/);
  if (!match) return null;
  const startMin = Number(match[1]) * 60 + Number(match[2]);
  const endMin = Number(match[3]) * 60 + Number(match[4]);
  return { startMin, endMin };
}
