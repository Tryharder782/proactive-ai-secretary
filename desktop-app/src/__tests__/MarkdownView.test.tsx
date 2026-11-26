import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { MarkdownView } from "../components/MarkdownView";

describe("MarkdownView", () => {
  it("renders Markdown headings, bold text, inline code, and copy button on fenced code", () => {
    const md = [
      "## План подготовки",
      "",
      "Проверь **ключевую формулу** и `status`.",
      "",
      "```ts",
      "const ready = true;",
      "```",
    ].join("\n");

    render(<MarkdownView content={md} />);

    expect(screen.getByRole("heading", { name: "План подготовки" })).toBeInTheDocument();
    expect(screen.getByText("ключевую формулу")).toBeInTheDocument();
    expect(screen.getByText("status")).toBeInTheDocument();
    expect(screen.getByText("const ready = true;")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Копировать" })).toBeInTheDocument();
  });
});
