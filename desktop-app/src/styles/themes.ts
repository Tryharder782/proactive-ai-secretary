export type AppUiStyle = "obsidian" | "focus" | "paper";

export interface AssistantThemeTokens {
  id: AppUiStyle;
  label: string;
  subtitle: string;
  canvas: string;
  surface: string;
  surfaceElevated: string;
  surfaceInteractive: string;
  borderSubtle: string;
  borderStrong: string;
  textPrimary: string;
  textSecondary: string;
  textMuted: string;
  accentPrimary: string;
  accentSecondary: string;
  accentTertiary: string;
  accentHighlight: string;
  accentInfo: string;
  onAccent: string;
  success: string;
  onSuccess: string;
  warning: string;
  danger: string;
  onDanger: string;
  spectrum: string[];
  isDark: boolean;
  cardCorner: number;
  controlCorner: number;
  chipCorner: number;
  cardElevation: number;
  useMonospaceTime: boolean;
  useEditorialSerifHeaders: boolean;
}

export const ASSISTANT_THEMES: Record<AppUiStyle, AssistantThemeTokens> = {
  obsidian: {
    id: "obsidian",
    label: "Обсидиан",
    subtitle: "Тёмное стекло и мягкое свечение спектра",
    canvas: "#07080B",
    surface: "#101218",
    surfaceElevated: "#161922",
    surfaceInteractive: "#1C202B",
    borderSubtle: "#242938",
    borderStrong: "#333B52",
    textPrimary: "#F3F5FA",
    textSecondary: "#A0A8BC",
    textMuted: "#6B7389",
    accentPrimary: "#60A5FA",
    accentSecondary: "#818CF8",
    accentTertiary: "#C084FC",
    accentHighlight: "#F472B6",
    accentInfo: "#38BDF8",
    onAccent: "#06111F",
    success: "#34D399",
    onSuccess: "#041A12",
    warning: "#FBBF24",
    danger: "#FB7185",
    onDanger: "#22050B",
    spectrum: ["#60A5FA", "#818CF8", "#C084FC", "#F472B6", "#38BDF8", "#60A5FA"],
    isDark: true,
    cardCorner: 20,
    controlCorner: 14,
    chipCorner: 999,
    cardElevation: 0,
    useMonospaceTime: false,
    useEditorialSerifHeaders: false,
  },
  focus: {
    id: "focus",
    label: "Фокус",
    subtitle: "Чистый OLED-контраст, янтарные акценты и моноширинный тайминг",
    canvas: "#000000",
    surface: "#0F1215",
    surfaceElevated: "#171C22",
    surfaceInteractive: "#212832",
    borderSubtle: "#232A33",
    borderStrong: "#34404F",
    textPrimary: "#EAEFF5",
    textSecondary: "#9BA7B6",
    textMuted: "#7D8998",
    accentPrimary: "#F59E0B",
    accentSecondary: "#38BDF8",
    accentTertiary: "#FBBF24",
    accentHighlight: "#10B981",
    accentInfo: "#38BDF8",
    onAccent: "#090A0C",
    success: "#10B981",
    onSuccess: "#04150E",
    warning: "#FBBF24",
    danger: "#FB7185",
    onDanger: "#23050C",
    spectrum: ["#F59E0B", "#FBBF24", "#10B981", "#38BDF8", "#F59E0B"],
    isDark: true,
    cardCorner: 12,
    controlCorner: 10,
    chipCorner: 8,
    cardElevation: 0,
    useMonospaceTime: true,
    useEditorialSerifHeaders: false,
  },
  paper: {
    id: "paper",
    label: "Бумага",
    subtitle: "Тёплый дневной режим, терракотовые акценты и журнальные заголовки",
    canvas: "#F5F2EB",
    surface: "#FFFFFF",
    surfaceElevated: "#EAE5DA",
    surfaceInteractive: "#E0D9CC",
    borderSubtle: "#DFD9CE",
    borderStrong: "#C5BDB0",
    textPrimary: "#181715",
    textSecondary: "#524E47",
    textMuted: "#635E55",
    accentPrimary: "#B4431F",
    accentSecondary: "#1D4ED8",
    accentTertiary: "#D97706",
    accentHighlight: "#15803D",
    accentInfo: "#1D4ED8",
    onAccent: "#FFFFFF",
    success: "#15803D",
    onSuccess: "#FFFFFF",
    warning: "#9A5B0A",
    danger: "#BE123C",
    onDanger: "#FFFFFF",
    spectrum: ["#B4431F", "#D97706", "#15803D", "#1D4ED8", "#B4431F"],
    isDark: false,
    cardCorner: 24,
    controlCorner: 16,
    chipCorner: 999,
    cardElevation: 2,
    useMonospaceTime: false,
    useEditorialSerifHeaders: true,
  },
};

export function normalizeUiStyle(raw: string | null | undefined): AppUiStyle {
  const val = (raw ?? "").trim().toLowerCase();
  if (val === "focus" || val === "paper" || val === "obsidian") {
    return val;
  }
  return "obsidian";
}

export function applyThemeToDocument(style: AppUiStyle, root?: HTMLElement): AssistantThemeTokens {
  const tokens = ASSISTANT_THEMES[style];
  const target = root ?? (typeof document !== "undefined" ? document.documentElement : null);
  if (target) {
    target.setAttribute("data-theme", style);
    target.style.colorScheme = tokens.isDark ? "dark" : "light";
    target.style.setProperty("--bg-canvas", tokens.canvas);
    target.style.setProperty("--bg-surface", tokens.surface);
    target.style.setProperty("--bg-elevated", tokens.surfaceElevated);
    target.style.setProperty("--bg-interactive", tokens.surfaceInteractive);
    target.style.setProperty("--border-subtle", tokens.borderSubtle);
    target.style.setProperty("--border-strong", tokens.borderStrong);
    target.style.setProperty("--text-primary", tokens.textPrimary);
    target.style.setProperty("--text-secondary", tokens.textSecondary);
    target.style.setProperty("--text-muted", tokens.textMuted);
    target.style.setProperty("--accent-primary", tokens.accentPrimary);
    target.style.setProperty("--accent-secondary", tokens.accentSecondary);
    target.style.setProperty("--accent-tertiary", tokens.accentTertiary);
    target.style.setProperty("--accent-highlight", tokens.accentHighlight);
    target.style.setProperty("--accent-info", tokens.accentInfo);
    target.style.setProperty("--on-accent", tokens.onAccent);
    target.style.setProperty("--status-success", tokens.success);
    target.style.setProperty("--on-success", tokens.onSuccess);
    target.style.setProperty("--status-warning", tokens.warning);
    target.style.setProperty("--status-danger", tokens.danger);
    target.style.setProperty("--on-danger", tokens.onDanger);
    target.style.setProperty("--radius-card", `${tokens.cardCorner}px`);
    target.style.setProperty("--radius-control", `${tokens.controlCorner}px`);
    target.style.setProperty("--radius-chip", `${tokens.chipCorner}px`);
    target.style.setProperty(
      "--shadow-card",
      tokens.cardElevation > 0 ? "0 6px 24px rgba(24, 23, 21, 0.08)" : "none"
    );
    target.style.setProperty(
      "--spectrum-gradient",
      `linear-gradient(135deg, ${tokens.spectrum.join(", ")})`
    );
  }
  return tokens;
}
