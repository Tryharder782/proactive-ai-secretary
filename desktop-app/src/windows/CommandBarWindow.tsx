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
    const unlistenP = subscribeEvent("command-bar-opened", () => {
      // keep existing state or refocus naturally
    });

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
    <div className="h-full w-full p-2 flex flex-col gap-2 overflow-hidden">
      <div
        className="flex items-center justify-between px-3.5 py-2 theme-card shrink-0"
        data-tauri-drag-region
      >
        <div className="flex items-center gap-2 pointer-events-none">
          <span
            className="w-2.5 h-2.5 rounded-full"
            style={{ backgroundImage: "var(--spectrum-gradient)" }}
          />
          <span className="text-xs font-semibold">Секретарь • Быстрая команда</span>
        </div>

        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={async () => {
              await tauriApi.showMainWindow();
              await tauriApi.hideCommandBar();
            }}
            className="inline-flex items-center gap-1 px-2 py-1 text-[11px] border theme-control cursor-pointer"
            style={{
              backgroundColor: "var(--bg-elevated)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <ExternalLink size={12} />
            <span>Главное окно</span>
          </button>
          <button
            type="button"
            onClick={() => void tauriApi.hideCommandBar()}
            className="p-1 rounded hover:opacity-80 cursor-pointer"
            style={{ color: "var(--text-muted)" }}
            aria-label="Скрыть (Esc)"
          >
            <X size={15} />
          </button>
        </div>
      </div>

      <div className="shrink-0">
        <AssistantComposer
          compact
          autoFocus
          hideCommandBarOnCapture
          interactionId={interactionId}
          onResetSession={() => setInteractionId(null)}
          onSubmit={handleSubmit}
        />
      </div>

      {reply && (
        <div className="flex-1 min-h-0 p-3.5 theme-card flex flex-col gap-2 overflow-hidden">
          <div className="flex items-center justify-between shrink-0">
            <span className="text-[11px] font-semibold uppercase tracking-wider" style={{ color: "var(--text-muted)" }}>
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
              className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] border theme-control cursor-pointer"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: speaking ? "var(--accent-primary)" : "var(--text-secondary)",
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
      )}
    </div>
  );
}
