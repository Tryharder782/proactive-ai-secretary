import type { ActiveNode, RoutingMode, RoutingSnapshot } from "../types/api";

export function formatRoutingBadge(snapshot: RoutingSnapshot | null): {
  label: string;
  detail: string;
  tone: "success" | "info" | "danger";
} {
  if (!snapshot) {
    return {
      label: "Проверка узлов…",
      detail: "Ищем локальный ПК-сервер и облако GCP",
      tone: "info",
    };
  }
  const active: ActiveNode = snapshot.active_node;
  if (active === "local") {
    const ms = snapshot.local_health.latency_ms;
    return {
      label: ms !== null ? `Локальный ПК • ${ms} мс` : "Локальный ПК",
      detail: snapshot.active_base_url ?? "http://127.0.0.1:8000",
      tone: "success",
    };
  }
  if (active === "gcp") {
    const ms = snapshot.gcp_health.latency_ms;
    return {
      label: ms !== null ? `GCP Cloud • ${ms} мс` : "GCP Cloud",
      detail: snapshot.active_base_url ?? "https://api.example.com",
      tone: "info",
    };
  }
  return {
    label: "Офлайн",
    detail: "Ни локальный сервер, ни GCP не отвечают",
    tone: "danger",
  };
}

export function describeRoutingMode(mode: RoutingMode): {
  title: string;
  description: string;
} {
  switch (mode) {
    case "auto":
      return {
        title: "Авто: ПК → GCP",
        description:
          "При запущенном сервере на ПК запросы идут локально (< 10 мс), при остановке — бесшовно переключаются на GCP.",
      };
    case "local":
      return {
        title: "Только локальный ПК",
        description: "Все запросы направляются на локальный сервер без отката в облако.",
      };
    case "gcp":
      return {
        title: "Только GCP Cloud",
        description: "Всегда использовать удалённый облачный сервер GCP.",
      };
  }
}

export function formatFailoverHint(snapshot: RoutingSnapshot): string {
  if (snapshot.mode === "auto" && snapshot.active_node === "gcp") {
    const err = snapshot.local_health.error ?? "локальный порт недоступен";
    return `Автопереключение на GCP (${err})`;
  }
  if (snapshot.mode === "auto" && snapshot.active_node === "local") {
    return "Работает быстрый локальный узел ПК";
  }
  return describeRoutingMode(snapshot.mode).title;
}
