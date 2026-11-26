import {
  AppWindow,
  Brain,
  Camera,
  CornerDownLeft,
  Loader2,
  RotateCcw,
  Sparkles,
  Volume2,
  X,
} from "lucide-react";
import { useState, type ClipboardEvent, type KeyboardEvent } from "react";
import { fileToCapturedImage } from "../lib/clipboardImage";
import { tauriApi } from "../lib/tauriBridge";
import type { CapturedImageResult } from "../types/api";

export interface ComposerSubmitData {
  text: string;
  mode: "assistant" | "question";
  deepPlanning: boolean;
  synthesizeTts: boolean;
  image: CapturedImageResult | null;
}

interface AssistantComposerProps {
  compact?: boolean;
  autoFocus?: boolean;
  hideCommandBarOnCapture?: boolean;
  interactionId: string | null;
  onResetSession: () => void;
  onSubmit: (data: ComposerSubmitData) => Promise<void>;
}

export function AssistantComposer({
  compact = false,
  autoFocus = false,
  hideCommandBarOnCapture = false,
  interactionId,
  onResetSession,
  onSubmit,
}: AssistantComposerProps) {
  const [text, setText] = useState("");
  const [mode, setMode] = useState<"assistant" | "question">("assistant");
  const [deepPlanning, setDeepPlanning] = useState(false);
  const [synthesizeTts, setSynthesizeTts] = useState(false);
  const [image, setImage] = useState<CapturedImageResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [capturing, setCapturing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleCapture = async (captureMode: "primary" | "active_window") => {
    setError(null);
    setCapturing(true);
    try {
      const res = await tauriApi.captureScreen(captureMode, hideCommandBarOnCapture);
      setImage(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setCapturing(false);
    }
  };

  const handlePaste = async (e: ClipboardEvent<HTMLTextAreaElement>) => {
    const items = e.clipboardData?.items;
    if (!items) return;
    for (const item of items) {
      if (item.type.startsWith("image/")) {
        const file = item.getAsFile();
        if (file) {
          e.preventDefault();
          setError(null);
          try {
            const captured = await fileToCapturedImage(file, "Вставлено из буфера");
            setImage(captured);
          } catch (err) {
            setError(err instanceof Error ? err.message : String(err));
          }
          return;
        }
      }
    }
  };

  const handleSend = async () => {
    const clean = text.trim();
    if (!clean && !image) return;
    setError(null);
    setBusy(true);
    try {
      await onSubmit({
        text: clean,
        mode,
        deepPlanning,
        synthesizeTts,
        image,
      });
      setText("");
      setImage(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      if (!busy) void handleSend();
    }
  };

  return (
    <div
      className={`${compact ? "p-3" : "p-4"} theme-card space-y-3`}
      style={{ borderColor: "var(--border-strong)" }}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div
          className="inline-flex p-0.5 border theme-control"
          style={{ backgroundColor: "var(--bg-elevated)", borderColor: "var(--border-subtle)" }}
        >
          <button
            type="button"
            onClick={() => setMode("assistant")}
            className="px-2.5 py-1 text-xs font-medium theme-control cursor-pointer transition-colors"
            style={{
              backgroundColor: mode === "assistant" ? "var(--accent-primary)" : "transparent",
              color: mode === "assistant" ? "var(--on-accent)" : "var(--text-secondary)",
            }}
          >
            Секретарь
          </button>
          <button
            type="button"
            onClick={() => setMode("question")}
            className="px-2.5 py-1 text-xs font-medium theme-control cursor-pointer transition-colors"
            style={{
              backgroundColor: mode === "question" ? "var(--accent-primary)" : "transparent",
              color: mode === "question" ? "var(--on-accent)" : "var(--text-secondary)",
            }}
          >
            Быстрый вопрос
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {mode === "assistant" && (
            <>
              <button
                type="button"
                onClick={() => setDeepPlanning((v) => !v)}
                className="inline-flex items-center gap-1 px-2.5 py-1 text-xs border theme-chip cursor-pointer"
                style={{
                  backgroundColor: deepPlanning ? "var(--bg-interactive)" : "var(--bg-elevated)",
                  borderColor: deepPlanning ? "var(--accent-secondary)" : "var(--border-subtle)",
                  color: deepPlanning ? "var(--accent-secondary)" : "var(--text-secondary)",
                }}
                title="Включить high thinking_level для сложного планирования"
              >
                <Brain size={13} />
                <span>Глубокий план</span>
              </button>

              <button
                type="button"
                onClick={() => setSynthesizeTts((v) => !v)}
                className="inline-flex items-center gap-1 px-2.5 py-1 text-xs border theme-chip cursor-pointer"
                style={{
                  backgroundColor: synthesizeTts ? "var(--bg-interactive)" : "var(--bg-elevated)",
                  borderColor: synthesizeTts ? "var(--accent-primary)" : "var(--border-subtle)",
                  color: synthesizeTts ? "var(--accent-primary)" : "var(--text-secondary)",
                }}
                title="Получить озвученный WAV-ответ от сервера"
              >
                <Volume2 size={13} />
                <span>Озвучить</span>
              </button>

              {interactionId && (
                <button
                  type="button"
                  onClick={onResetSession}
                  className="inline-flex items-center gap-1 px-2.5 py-1 text-xs border theme-chip cursor-pointer"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-secondary)",
                  }}
                  title="Сбросить previous_interaction_id и начать свежий контекст"
                >
                  <RotateCcw size={12} />
                  <span>Новая ветка</span>
                </button>
              )}
            </>
          )}
        </div>
      </div>

      {image && (
        <div
          className="flex items-center gap-3 p-2 border theme-elevated"
          style={{ borderColor: "var(--border-strong)" }}
        >
          <img
            src={`data:${image.image_mime_type};base64,${image.image_base64}`}
            alt="Прикреплённый снимок"
            className="h-14 w-24 object-cover rounded border"
            style={{ borderColor: "var(--border-subtle)" }}
          />
          <div className="flex-1 min-w-0">
            <div className="text-xs font-medium truncate">{image.source_label}</div>
            <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
              {image.width}×{image.height} • {(image.byte_count / 1024).toFixed(0)} КБ
            </div>
          </div>
          <button
            type="button"
            onClick={() => setImage(null)}
            className="p-1.5 rounded hover:opacity-80 cursor-pointer"
            style={{ color: "var(--text-muted)" }}
            aria-label="Убрать снимок"
          >
            <X size={16} />
          </button>
        </div>
      )}

      <textarea
        autoFocus={autoFocus}
        rows={compact ? 2 : 3}
        value={text}
        onChange={(e) => setText(e.target.value)}
        onPaste={handlePaste}
        onKeyDown={handleKeyDown}
        placeholder={
          mode === "assistant"
            ? "Напиши задачу, перенос, или вставь скриншот (Ctrl+V)… Enter — отправить"
            : "Задай быстрый вопрос, погоду или спроси про экран (без изменения задач)…"
        }
        className="w-full resize-none bg-transparent text-sm outline-none leading-relaxed"
        style={{ color: "var(--text-primary)" }}
      />

      {error && (
        <div
          className="px-3 py-2 text-xs theme-control border"
          style={{
            backgroundColor: "var(--bg-elevated)",
            borderColor: "var(--status-danger)",
            color: "var(--status-danger)",
          }}
        >
          {error}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-2 pt-1 border-t" style={{ borderColor: "var(--border-subtle)" }}>
        <div className="flex flex-wrap items-center gap-1.5">
          <button
            type="button"
            disabled={capturing || busy}
            onClick={() => void handleCapture("primary")}
            className="inline-flex items-center gap-1.5 px-2.5 py-1.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <Camera size={14} />
            <span>{capturing ? "Захват…" : "Снимок экрана"}</span>
          </button>

          <button
            type="button"
            disabled={capturing || busy}
            onClick={() => void handleCapture("active_window")}
            className="inline-flex items-center gap-1.5 px-2.5 py-1.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <AppWindow size={14} />
            <span>Активное окно</span>
          </button>
        </div>

        <button
          type="button"
          disabled={busy || (!text.trim() && !image)}
          onClick={() => void handleSend()}
          className="inline-flex items-center gap-1.5 px-4 py-1.5 text-xs font-semibold theme-control cursor-pointer disabled:opacity-45"
          style={{
            backgroundColor: "var(--accent-primary)",
            color: "var(--on-accent)",
          }}
        >
          {busy ? <Loader2 size={14} className="animate-spin" /> : <Sparkles size={14} />}
          <span>{busy ? "Думаю…" : "Отправить"}</span>
          {!busy && <CornerDownLeft size={12} className="opacity-75" />}
        </button>
      </div>
    </div>
  );
}
