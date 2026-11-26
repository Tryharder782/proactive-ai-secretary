import { describe, expect, it } from "vitest";
import {
  describeRoutingMode,
  formatFailoverHint,
  formatRoutingBadge,
} from "../lib/adaptiveRouter";
import type { RoutingSnapshot } from "../types/api";

describe("adaptiveRouter helpers", () => {
  it("renders null snapshot as checking state", () => {
    const badge = formatRoutingBadge(null);
    expect(badge.label).toContain("Проверка");
    expect(badge.tone).toBe("info");
  });

  it("formats local active node with millisecond latency", () => {
    const snap: RoutingSnapshot = {
      mode: "auto",
      active_node: "local",
      active_base_url: "http://127.0.0.1:8000",
      local_health: { reachable: true, latency_ms: 4, status_code: 200, error: null },
      gcp_health: { reachable: true, latency_ms: 340, status_code: 200, error: null },
      checked_at_ms: 1000,
    };
    const badge = formatRoutingBadge(snap);
    expect(badge.label).toBe("Локальный ПК • 4 мс");
    expect(badge.tone).toBe("success");
    expect(formatFailoverHint(snap)).toContain("локальный узел ПК");
  });

  it("formats automatic GCP failover hint when local node is unreachable", () => {
    const snap: RoutingSnapshot = {
      mode: "auto",
      active_node: "gcp",
      active_base_url: "https://api.example.com",
      local_health: { reachable: false, latency_ms: null, status_code: null, error: "Недоступен" },
      gcp_health: { reachable: true, latency_ms: 320, status_code: 200, error: null },
      checked_at_ms: 2000,
    };
    const badge = formatRoutingBadge(snap);
    expect(badge.label).toBe("GCP Cloud • 320 мс");
    expect(badge.tone).toBe("info");
    expect(formatFailoverHint(snap)).toContain("Автопереключение на GCP");
  });

  it("describes all three routing modes in Russian", () => {
    expect(describeRoutingMode("auto").title).toContain("Авто");
    expect(describeRoutingMode("local").title).toContain("Только локальный");
    expect(describeRoutingMode("gcp").title).toContain("Только GCP");
  });
});
