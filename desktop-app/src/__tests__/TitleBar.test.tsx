import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { TitleBar } from "../components/TitleBar";

describe("TitleBar", () => {
  it("renders Russian brand, active hotkey pill, routing beacon, and window controls safely outside Tauri", () => {
    render(
      <TitleBar
        activeTab="dashboard"
        routing={{
          mode: "auto",
          active_node: "local",
          active_base_url: "http://127.0.0.1:8000",
          local_health: { reachable: true, latency_ms: 5, status_code: 200, error: null },
          gcp_health: { reachable: true, latency_ms: 310, status_code: 200, error: null },
          checked_at_ms: 1000,
        }}
        probing={false}
        registeredHotkey="Alt+Space"
        focusPillOpen={false}
        onProbeRouting={vi.fn()}
        onOpenCommandBar={vi.fn()}
        onToggleFocusPill={vi.fn()}
      />
    );

    expect(screen.getByText("Секретарь")).toBeInTheDocument();
    expect(screen.getByText("Пульт дня")).toBeInTheDocument();
    expect(screen.getByText("Alt+Space")).toBeInTheDocument();
    expect(screen.getByText("Локальный ПК • 5 мс")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Свернуть окно" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Развернуть окно" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Закрыть окно" })).toBeInTheDocument();
  });
});
