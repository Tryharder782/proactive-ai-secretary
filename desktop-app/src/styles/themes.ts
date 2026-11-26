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
  // Optical Glassmorphism tokens
  glassSurface: string;
  glassElevated: string;
  glassInteractive: string;
  glassRail: string;
  glassHeader: string;
  glassBorder: string;
  glassBorderStrong: string;
  glassSpecular: string;
  glassShadow: string;
  glassInnerRim: string;
  glassInputBg: string;
  glassBlurPx: number;
  glassSaturatePct: number;
  orbPrimary: string;
  orbSecondary: string;
  orbTertiary: string;
  accentGlow: string;
}

export const ASSISTANT_THEMES: Record<AppUiStyle, AssistantThemeTokens> = {
  obsidian: {
    id: "obsidian",
    label: "Обсидиан",
    subtitle: "Дымчатое кристальное стекло с сапфировым и фиалковым свечением",
    canvas: "#07080B",
    surface: "#101218",
    surfaceElevated: "#161922",
    surfaceInteractive: "#1C202B",
    borderSubtle: "#242938",
    borderStrong: "#333B52",
    textPrimary: "#F3F5FA",
    textSecondary: "#B4BCD0",
    textMuted: "#7E879E",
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
    glassSurface: "rgba(18, 22, 34, 0.56)",
    glassElevated: "rgba(26, 32, 48, 0.58)",
    glassInteractive: "rgba(38, 46, 68, 0.68)",
    glassRail: "rgba(14, 17, 27, 0.60)",
    glassHeader: "rgba(12, 15, 24, 0.54)",
    glassBorder: "rgba(255, 255, 255, 0.11)",
    glassBorderStrong: "rgba(255, 255, 255, 0.22)",
    glassSpecular: "rgba(255, 255, 255, 0.16)",
    glassShadow: "0 18px 44px rgba(0, 0, 0, 0.44), 0 2px 10px rgba(0, 0, 0, 0.28)",
    glassInnerRim: "inset 0 1px 0 rgba(255, 255, 255, 0.16), inset 0 0 0 1px rgba(255, 255, 255, 0.04)",
    glassInputBg: "rgba(10, 13, 21, 0.56)",
    glassBlurPx: 28,
    glassSaturatePct: 185,
    orbPrimary: "rgba(96, 165, 250, 0.34)",
    orbSecondary: "rgba(192, 132, 252, 0.28)",
    orbTertiary: "rgba(244, 114, 182, 0.22)",
    accentGlow: "0 0 24px rgba(96, 165, 250, 0.34)",
  },
  focus: {
    id: "focus",
    label: "Фокус",
    subtitle: "Тактическое матовое стекло на OLED-глубине с янтарным HUD",
    canvas: "#000000",
    surface: "#0F1215",
    surfaceElevated: "#171C22",
    surfaceInteractive: "#212832",
    borderSubtle: "#232A33",
    borderStrong: "#34404F",
    textPrimary: "#EAEFF5",
    textSecondary: "#AAB6C5",
    textMuted: "#8490A0",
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
    glassSurface: "rgba(15, 19, 24, 0.68)",
    glassElevated: "rgba(23, 28, 36, 0.72)",
    glassInteractive: "rgba(33, 41, 52, 0.78)",
    glassRail: "rgba(11, 14, 18, 0.74)",
    glassHeader: "rgba(10, 13, 17, 0.70)",
    glassBorder: "rgba(255, 255, 255, 0.10)",
    glassBorderStrong: "rgba(245, 158, 11, 0.34)",
    glassSpecular: "rgba(255, 232, 184, 0.14)",
    glassShadow: "0 16px 40px rgba(0, 0, 0, 0.64), 0 1px 6px rgba(0, 0, 0, 0.45)",
    glassInnerRim: "inset 0 1px 0 rgba(255, 232, 184, 0.14), inset 0 0 0 1px rgba(255, 255, 255, 0.03)",
    glassInputBg: "rgba(8, 10, 14, 0.72)",
    glassBlurPx: 24,
    glassSaturatePct: 165,
    orbPrimary: "rgba(245, 158, 11, 0.25)",
    orbSecondary: "rgba(16, 185, 129, 0.20)",
    orbTertiary: "rgba(56, 189, 248, 0.20)",
    accentGlow: "0 0 22px rgba(245, 158, 11, 0.30)",
  },
  paper: {
    id: "paper",
    label: "Бумага",
    subtitle: "Фарфоровый дневной фрост в стиле VisionOS с мягкой тенью и антиквой",
    canvas: "#F5F2EB",
    surface: "#FFFFFF",
    surfaceElevated: "#EAE5DA",
    surfaceInteractive: "#E0D9CC",
    borderSubtle: "#DFD9CE",
    borderStrong: "#C5BDB0",
    textPrimary: "#181715",
    textSecondary: "#4B4740",
    textMuted: "#686259",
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
    glassSurface: "rgba(255, 255, 255, 0.64)",
    glassElevated: "rgba(255, 252, 246, 0.72)",
    glassInteractive: "rgba(244, 239, 230, 0.84)",
    glassRail: "rgba(255, 254, 251, 0.60)",
    glassHeader: "rgba(255, 253, 249, 0.66)",
    glassBorder: "rgba(24, 23, 21, 0.09)",
    glassBorderStrong: "rgba(24, 23, 21, 0.18)",
    glassSpecular: "rgba(255, 255, 255, 0.92)",
    glassShadow: "0 14px 36px rgba(24, 23, 21, 0.08), 0 2px 8px rgba(24, 23, 21, 0.04)",
    glassInnerRim: "inset 0 1px 0 rgba(255, 255, 255, 0.92), inset 0 0 0 1px rgba(255, 255, 255, 0.45)",
    glassInputBg: "rgba(255, 255, 255, 0.68)",
    glassBlurPx: 32,
    glassSaturatePct: 200,
    orbPrimary: "rgba(180, 67, 31, 0.22)",
    orbSecondary: "rgba(29, 78, 216, 0.16)",
    orbTertiary: "rgba(21, 128, 61, 0.17)",
    accentGlow: "0 6px 20px rgba(180, 67, 31, 0.24)",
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
    target.style.setProperty("--shadow-card", tokens.glassShadow);
    target.style.setProperty(
      "--spectrum-gradient",
      `linear-gradient(135deg, ${tokens.spectrum.join(", ")})`
    );
    // Optical Glassmorphism variables
    target.style.setProperty("--glass-surface", tokens.glassSurface);
    target.style.setProperty("--glass-elevated", tokens.glassElevated);
    target.style.setProperty("--glass-interactive", tokens.glassInteractive);
    target.style.setProperty("--glass-rail", tokens.glassRail);
    target.style.setProperty("--glass-header", tokens.glassHeader);
    target.style.setProperty("--glass-border", tokens.glassBorder);
    target.style.setProperty("--glass-border-strong", tokens.glassBorderStrong);
    target.style.setProperty("--glass-specular", tokens.glassSpecular);
    target.style.setProperty("--glass-shadow", tokens.glassShadow);
    target.style.setProperty("--glass-inner-rim", tokens.glassInnerRim);
    target.style.setProperty("--glass-input-bg", tokens.glassInputBg);
    target.style.setProperty("--glass-blur", `${tokens.glassBlurPx}px`);
    target.style.setProperty("--glass-saturate", `${tokens.glassSaturatePct}%`);
    target.style.setProperty("--orb-1", tokens.orbPrimary);
    target.style.setProperty("--orb-2", tokens.orbSecondary);
    target.style.setProperty("--orb-3", tokens.orbTertiary);
    target.style.setProperty("--accent-glow", tokens.accentGlow);
  }
  return tokens;
}
