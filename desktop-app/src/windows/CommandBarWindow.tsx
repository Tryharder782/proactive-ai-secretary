import { ExternalLink, Volume2, VolumeX, X } from "lucide-react";
import { useEffect, useState } from "react";
import { AssistantComposer, type ComposerSubmitData } from "../components/AssistantComposer";
import { MarkdownView } from "../components/MarkdownView";
import { playWavBase64, speakRussianText, stopSpokenAudio } from "../lib/audioEngine";
import { subscribeEvent, tauriApi } from "../lib/tauriBridge";

export function CommandBarWindow() {
  const [interactionId, setInteractionId] = useState<string | null>(null);
  const [reply, setReply] = useState<string | null>(null);
  const [replyWav, setReplyWav] = useState<string | null>(null);
  const [speaking, setSpeaking] = useState(false);

  useEffect(() => {
    document.documentElement.classList.add("window-transparent");
    document.body.classList.add("window-transparent");

    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape") {
        void tauriApi.hideCommandBar();
      }
    };
    window.addEventListener("keydown", onKey);
    const unlistenP = subscribeEvent("command-bar-opened", () => {});

    return () => {
      window.removeEventListener("keydown", onKey);
      void unlistenP.then((fn) => fn());
    };
  }, []);

  const handleSubmit = async (data: ComposerSubmitData) => {
    if (data.mode === "question") {
      const res = await tauriApi.askQuestion({
        question: data.text,
        image_base64: data.image?.image_base64 ?? null,
        image_mime_type: data.image?.image_mime_type ?? null,
      });
      setReply(res.answer);
      setReplyWav(null);
      return;
    }

    const res = await tauriApi.sendVoiceTurn({
      voice_transcript: data.text,
      trigger_source: "assist_overlay",
      previous_interaction_id: interactionId,
      force_deep_planning: data.deepPlanning,
      image_base64: data.image?.image_base64 ?? null,
      image_mime_type: data.image?.image_mime_type ?? null,
      synthesize_reply_audio: data.synthesizeTts ? true : false,
    });
    setInteractionId(res.interaction_id);
    setReply(res.spoken_reply);
    setReplyWav(res.tts_audio_base64 ?? null);
    if (data.synthesizeTts && res.tts_audio_base64) {
      void playWavBase64(res.tts_audio_base64).catch(() => {});
    }
  };

  return (
    <div className="h-full w-full p-3 flex flex-col overflow-hidden">
      <div
        className="h-full w-full p-3 flex flex-col gap-2.5 overflow-hidden relative rounded-[26px] glass-panel-strong"
        style={{
          borderColor: "var(--glass-border-strong)",
        }}
      >
        {/* Subtle internal aurora sheen for crisp Glassmorphism depth */}
        <div
          aria-hidden="true"
          className="absolute -top-20 -right-16 w-56 h-56 rounded-full pointer-events-none"
          style={{
            background: "radial-gradient(circle, var(--orb-1) 0%, transparent 72%)",
            filter: "blur(40px)",
          }}
        />
        <div
          aria-hidden="true"
          className="absolute -bottom-20 -left-16 w-52 h-52 rounded-full pointer-events-none"
          style={{
            background: "radial-gradient(circle, var(--orb-2) 0%, transparent 72%)",
            filter: "blur(40px)",
          }}
        />

        <div
          className="relative z-10 flex items-center justify-between px-3 py-1.5 glass-elevated shrink-0"
          data-tauri-drag-region
        >
          <div data-tauri-drag-region className="flex items-center gap-2">
            <span
              data-tauri-drag-region
              className="w-2.5 h-2.5 rounded-full"
              style={{ backgroundImage: "var(--spectrum-gradient)", boxShadow: "var(--accent-glow)" }}
            />
            <span data-tauri-drag-region className="text-xs font-semibold">
              Секретарь • Быстрая команда
            </span>
          </div>

          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={async () => {
                await tauriApi.showMainWindow();
                await tauriApi.hideCommandBar();
              }}
              className="inline-flex items-center gap-1 px-2.5 py-1 text-[11px] glass-btn-secondary cursor-pointer"
            >
              <ExternalLink size={12} />
              <span>Главное окно</span>
            </button>
            <button
              type="button"
              onClick={() => void tauriApi.hideCommandBar()}
              className="p-1.5 rounded-lg hover:bg-white/10 cursor-pointer"
              style={{ color: "var(--text-muted)" }}
              aria-label="Скрыть (Esc)"
            >
              <X size={15} />
            </button>
          </div>
        </div>

        <div className="relative z-10 shrink-0">
          <AssistantComposer
            compact
            autoFocus
            hideCommandBarOnCapture
            interactionId={interactionId}
            onResetSession={() => setInteractionId(null)}
            onSubmit={handleSubmit}
          />
        </div>

        {reply ? (
          <div className="relative z-10 flex-1 min-h-0 p-3.5 glass-elevated flex flex-col gap-2 overflow-hidden">
            <div className="flex items-center justify-between shrink-0">
              <span
                className="text-[11px] font-semibold uppercase tracking-wider"
                style={{ color: "var(--text-muted)" }}
              >
                Ответ
              </span>
              <button
                type="button"
                onClick={() => {
                  if (speaking) {
                    stopSpokenAudio();
                    setSpeaking(false);
                  } else {
                    setSpeaking(true);
                    speakRussianText(reply, replyWav, () => setSpeaking(false));
                  }
                }}
                className="inline-flex items-center gap-1 px-2.5 py-0.5 text-[11px] glass-btn-secondary cursor-pointer"
                style={{
                  color: speaking ? "var(--accent-primary)" : undefined,
                }}
              >
                {speaking ? <VolumeX size={12} /> : <Volume2 size={12} />}
                <span>{speaking ? "Стоп" : "Озвучить"}</span>
              </button>
            </div>
            <div className="flex-1 overflow-y-auto pr-1">
              <MarkdownView content={reply} compact />
            </div>
          </div>
        ) : (
          <div
            className="relative z-10 flex-1 flex items-end justify-between px-2 pb-0.5 text-[11px]"
            style={{ color: "var(--text-muted)" }}
          >
            <span>Enter — отправить • Shift+Enter — новая строка</span>
            <span>Ctrl+V — скрин • Esc — скрыть</span>
          </div>
        )}
      </div>
    </div>
  );
}
