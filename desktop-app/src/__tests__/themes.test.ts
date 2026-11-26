import { describe, expect, it } from "vitest";
import { applyThemeToDocument, ASSISTANT_THEMES, normalizeUiStyle } from "../styles/themes";

describe("ASSISTANT_THEMES", () => {
  it("matches exact Android AssistantThemeTokens hex colors and structural flags", () => {
    expect(ASSISTANT_THEMES.obsidian.canvas).toBe("#07080B");
    expect(ASSISTANT_THEMES.obsidian.surface).toBe("#101218");
    expect(ASSISTANT_THEMES.obsidian.accentPrimary).toBe("#60A5FA");
    expect(ASSISTANT_THEMES.obsidian.cardCorner).toBe(20);
    expect(ASSISTANT_THEMES.obsidian.useMonospaceTime).toBe(false);
    expect(ASSISTANT_THEMES.obsidian.useEditorialSerifHeaders).toBe(false);

    expect(ASSISTANT_THEMES.focus.canvas).toBe("#000000");
    expect(ASSISTANT_THEMES.focus.surface).toBe("#0F1215");
    expect(ASSISTANT_THEMES.focus.accentPrimary).toBe("#F59E0B");
    expect(ASSISTANT_THEMES.focus.success).toBe("#10B981");
    expect(ASSISTANT_THEMES.focus.cardCorner).toBe(12);
    expect(ASSISTANT_THEMES.focus.useMonospaceTime).toBe(true);
    expect(ASSISTANT_THEMES.focus.useEditorialSerifHeaders).toBe(false);

    expect(ASSISTANT_THEMES.paper.canvas).toBe("#F5F2EB");
    expect(ASSISTANT_THEMES.paper.surface).toBe("#FFFFFF");
    expect(ASSISTANT_THEMES.paper.accentPrimary).toBe("#B4431F");
    expect(ASSISTANT_THEMES.paper.success).toBe("#15803D");
    expect(ASSISTANT_THEMES.paper.cardCorner).toBe(24);
    expect(ASSISTANT_THEMES.paper.isDark).toBe(false);
    expect(ASSISTANT_THEMES.paper.useEditorialSerifHeaders).toBe(true);
  });

  it("normalizes unknown style strings back to obsidian", () => {
    expect(normalizeUiStyle("FOCUS")).toBe("focus");
    expect(normalizeUiStyle("Paper")).toBe("paper");
    expect(normalizeUiStyle("invalid")).toBe("obsidian");
    expect(normalizeUiStyle(null)).toBe("obsidian");
  });

  it("applies CSS custom properties onto target root element", () => {
    const el = document.createElement("div");
    applyThemeToDocument("focus", el);
    expect(el.getAttribute("data-theme")).toBe("focus");
    expect(el.style.getPropertyValue("--bg-canvas")).toBe("#000000");
    expect(el.style.getPropertyValue("--accent-primary")).toBe("#F59E0B");
    expect(el.style.getPropertyValue("--radius-card")).toBe("12px");
  });
});
