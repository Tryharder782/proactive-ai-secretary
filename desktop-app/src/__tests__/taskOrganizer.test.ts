import { describe, expect, it } from "vitest";
import {
  buildWeekColumns,
  filterOverviewTasksByTab,
  formatCheckInBadge,
  groupPlanTasksBySections,
  isoMinutesFromMidnight,
  requiresDeadlineConfirmation,
} from "../lib/taskOrganizer";
import type { OverviewTaskItem } from "../types/api";

function makeTask(overrides: Partial<OverviewTaskItem>): OverviewTaskItem {
  return {
    id: "t-1",
    title: "Задача",
    category: "project",
    status: "pending",
    scheduled_at_local_iso: "2026-11-27T14:30:00+09:00",
    check_in_at_local_iso: null,
    deadline_local_iso: null,
    duration_min: 45,
    escalation_level: "soft_push",
    snooze_count: 0,
    excuse_history: [],
    fallback_action: null,
    delegatable_to_ai: false,
    homework_ready: false,
    recurrence_rule: null,
    completed_at_local_iso: null,
    ...overrides,
  };
}

describe("taskOrganizer", () => {
  it("filters overview tasks into Plan / Done / Missed tabs", () => {
    const items = [
      makeTask({ id: "1", status: "pending" }),
      makeTask({ id: "2", status: "in_progress" }),
      makeTask({ id: "3", status: "completed" }),
      makeTask({ id: "4", status: "failed_abandoned" }),
      makeTask({ id: "5", status: "cancelled" }),
    ];

    expect(filterOverviewTasksByTab(items, "plan").map((t) => t.id)).toEqual(["1", "2"]);
    expect(filterOverviewTasksByTab(items, "done").map((t) => t.id)).toEqual(["3"]);
    expect(filterOverviewTasksByTab(items, "missed").map((t) => t.id)).toEqual(["4", "5"]);
  });

  it("formats Проверка HH:MM check-in badge only when in_progress", () => {
    const active = makeTask({
      status: "in_progress",
      check_in_at_local_iso: "2026-11-27T16:45:00+09:00",
    });
    const pending = makeTask({
      status: "pending",
      check_in_at_local_iso: "2026-11-27T16:45:00+09:00",
    });
    expect(formatCheckInBadge(active)).toBe("Проверка 16:45");
    expect(formatCheckInBadge(pending)).toBeNull();
  });

  it("detects deadline confirmation requirement and computes timeline minutes", () => {
    expect(
      requiresDeadlineConfirmation(makeTask({ deadline_local_iso: "2026-11-27T23:59:00+09:00" }))
    ).toBe(true);
    expect(requiresDeadlineConfirmation(makeTask({ deadline_local_iso: null }))).toBe(false);
    expect(isoMinutesFromMidnight("2026-11-27T14:30:00+09:00")).toBe(14 * 60 + 30);
  });

  it("groups plan tasks into activeNow, todayUpcoming, and laterDays", () => {
    const cols = buildWeekColumns("2026-11-27T10:00:00+09:00");
    expect(cols).toHaveLength(7);
    expect(cols[0].dateKey).toBe("2026-11-27");

    const grouped = groupPlanTasksBySections(
      [
        makeTask({ id: "a", status: "in_progress", scheduled_at_local_iso: "2026-11-27T10:00:00+09:00" }),
        makeTask({ id: "b", status: "pending", scheduled_at_local_iso: "2026-11-27T18:00:00+09:00" }),
        makeTask({ id: "c", status: "pending", scheduled_at_local_iso: "2026-11-28T09:30:00+09:00" }),
      ],
      "2026-11-27"
    );
    expect(grouped.activeNow.map((t) => t.id)).toEqual(["a"]);
    expect(grouped.todayUpcoming.map((t) => t.id)).toEqual(["b"]);
    expect(grouped.laterDays).toHaveLength(1);
    expect(grouped.laterDays[0].dateKey).toBe("2026-11-28");
  });
});
