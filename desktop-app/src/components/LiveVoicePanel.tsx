import { Camera, Mic, MicOff, PhoneCall, PhoneOff, Radio, Trash2 } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { LiveAudioEngine } from "../lib/audioEngine";
import { subscribeEvent, tauriApi } from "../lib/tauriBridge";
import type { CapturedImageResult } from "../types/api";

interface LiveTranscriptItem {
  id: string;
  source: "user" | "assistant" | "tool";
  text: string;
  finished?: boolean;
}

interface LiveVoicePanelProps {
  hasToken: boolean;
  lockedTaskId?: string | null;
  onTasksMutated?: () => void;
}

export function LiveVoicePanel({
  hasToken,
  lockedTaskId = null,
  onTasksMutated,
}: LiveVoicePanelProps) {
  const [connState, setConnState] = useState<"disconnected" | "connecting" | "connected" | "error">("disconnected");
  const [turnState, setTurnState] = useState<string>("idle");
  const [liveSessionId, setLiveSessionId] = useState<string | null>(null);
  const [pttMode, setPttMode] = useState(false);
  const [micMuted, setMicMuted] = useState(false);
  const [pttHolding, setPttHolding] = useState(false);
  const [volume, setVolume] = useState(0);
  const [attachedImage, setAttachedImage] = useState<CapturedImageResult | null>(null);
  const [transcripts, setTranscripts] = useState<LiveTranscriptItem[]>([]);
  const [error, setError] = useState<string | null>(null);

  const engineRef = useRef<LiveAudioEngine | null>(null);

  useEffect(() => {
    const engine = new LiveAudioEngine();
    engineRef.current = engine;

    const unlistenPromises = [
      subscribeEvent<{ state: string; message?: string | null }>("live-status", (ev) => {
        if (ev.state === "connecting" || ev.state === "connected" || ev.state === "disconnected" || ev.state === "error") {
          setConnState(ev.state);
        }
        if (ev.message) setError(ev.message);
        if (ev.state === "disconnected") {
          setLiveSessionId(null);
          setTurnState("idle");
          void engine.stopCapture();
        }
      }),
      subscribeEvent<string>("live-audio", (pcm24B64) => {
        engine.enqueuePcm24kBase64(pcm24B64);
      }),
      subscribeEvent<Record<string, unknown>>("live-json", (frame) => {
        const type = String(frame.type ?? "");
        if (type === "session_ready") {
          setLiveSessionId(typeof frame.live_session_id === "string" ? frame.live_session_id : null);
        } else if (type === "turn_state") {
          setTurnState(String(frame.state ?? "idle"));
        } else if (type === "transcript") {
          const source = frame.source === "user" ? "user" : "assistant";
          const interrupted = Boolean(frame.interrupted);
          if (interrupted) {
            engine.interruptPlayback();
          }
          const txt = typeof frame.text === "string" ? frame.text : "";
          const finished = Boolean(frame.finished);
          if (txt.trim()) {
            setTranscripts((prev) => {
              const last = prev[prev.length - 1];
              if (last && last.source === source && !last.finished) {
                const updated = [...prev];
                updated[updated.length - 1] = {
                  ...last,
                  text: last.text + txt,
                  finished,
                };
                return updated;
              }
              return [...prev.slice(-40), { id: crypto.randomUUID(), source, text: txt, finished }];
            });
          }
        } else if (type === "tool_result") {
          const name = String(frame.name ?? "tool");
          const ok = Boolean(frame.ok);
          setTranscripts((prev) => [
            ...prev.slice(-40),
            {
              id: crypto.randomUUID(),
              source: "tool",
              text: `${ok ? "✓" : "✗"} Инструмент: ${name}`,
              finished: true,
            },
          ]);
          if (ok) {
            void tauriApi.notifyTasksChanged();
            onTasksMutated?.();
          }
        } else if (type === "error") {
          setError(String(frame.message ?? "Ошибка Live Voice"));
        }
      }),
    ];

    return () => {
      void Promise.all(unlistenPromises).then((fns) => fns.forEach((fn) => fn()));
      void engine.dispose();
    };
  }, []);

  useEffect(() => {
    if (!engineRef.current) return;
    const effectiveMuted = pttMode ? !pttHolding : micMuted;
    engineRef.current.setMuted(effectiveMuted);
  }, [pttMode, pttHolding, micMuted]);

  const handleConnect = async () => {
    if (!hasToken) {
      setError("Сначала сохраните токен устройства в Настройках.");
      return;
    }
    setError(null);
    try {
      await tauriApi.liveConnect(lockedTaskId);
      await engineRef.current?.startCapture(
        (b64) => {
          void tauriApi.liveSendPcmBase64(b64);
        },
        (rms) => setVolume(rms)
      );
      if (pttMode) {
        engineRef.current?.setMuted(true);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
      await tauriApi.liveDisconnect().catch(() => {});
    }
  };

  const handleDisconnect = async () => {
    await engineRef.current?.stopCapture();
    engineRef.current?.interruptPlayback();
    await tauriApi.liveDisconnect();
  };

  const handleAttachScreen = async () => {
    if (!liveSessionId) return;
    setError(null);
    try {
      const cap = await tauriApi.captureScreen("primary", false);
      await tauriApi.liveAttachImage(liveSessionId, cap.image_base64, cap.image_mime_type);
      setAttachedImage(cap);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  };

  const handleClearImage = async () => {
    if (!liveSessionId) return;
    await tauriApi.liveClearImage(liveSessionId).catch(() => {});
    setAttachedImage(null);
  };

  const handlePttStart = () => {
    if (connState !== "connected" || !pttMode) return;
    setPttHolding(true);
  };

  const handlePttEnd = () => {
    if (connState !== "connected" || !pttMode) return;
    setPttHolding(false);
    void tauriApi.liveSendControl({ type: "audio_stream_end" });
  };

  const turnLabel: Record<string, string> = {
    idle: "Ожидание",
    speech_start: "Слушаю вас…",
    input_ended: "Думаю…",
    tool_running: "Выполняю команду…",
    complete: "Ответ завершён",
    ignored_noise: "Шум отфильтрован",
  };

  return (
    <div className="space-y-4">
      <div className="p-6 theme-card flex flex-col items-center text-center gap-5">
        <div
          className="w-28 h-28 rounded-full flex items-center justify-center transition-transform duration-150 shadow-lg"
          style={{
            backgroundImage: "var(--spectrum-gradient)",
            transform: `scale(${1 + volume * 0.22})`,
            opacity: connState === "connected" ? 1 : 0.65,
          }}
        >
          <div
            className="w-24 h-24 rounded-full flex items-center justify-center"
            style={{ backgroundColor: "var(--bg-canvas)" }}
          >
            <Radio
              size={34}
              style={{
                color:
                  connState === "connected" ? "var(--accent-primary)" : "var(--text-muted)",
              }}
            />
          </div>
        </div>

        <div className="space-y-1">
          <div className="text-base font-semibold">
            {connState === "connected"
              ? turnLabel[turnState] ?? turnState
              : connState === "connecting"
                ? "Подключение к Live Voice…"
                : "Голосовой канал отключён"}
          </div>
          <div className="text-xs" style={{ color: "var(--text-secondary)" }}>
            16 кГц PCM вверх • 24 кГц PCM ответ • Авторизация Bearer в WebSocket
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-center gap-2.5">
          {connState !== "connected" ? (
            <button
              type="button"
              disabled={connState === "connecting" || !hasToken}
              onClick={() => void handleConnect()}
              className="inline-flex items-center gap-2 px-5 py-2.5 text-sm font-semibold theme-control cursor-pointer disabled:opacity-50"
              style={{ backgroundColor: "var(--status-success)", color: "var(--on-success)" }}
            >
              <PhoneCall size={16} />
              <span>{connState === "connecting" ? "Подключаюсь…" : "Начать разговор"}</span>
            </button>
          ) : (
            <>
              {!pttMode ? (
                <button
                  type="button"
                  onClick={() => setMicMuted((m) => !m)}
                  className="inline-flex items-center gap-2 px-4 py-2.5 text-sm font-medium border theme-control cursor-pointer"
                  style={{
                    backgroundColor: micMuted ? "var(--bg-elevated)" : "var(--accent-primary)",
                    borderColor: micMuted ? "var(--border-strong)" : "var(--accent-primary)",
                    color: micMuted ? "var(--text-primary)" : "var(--on-accent)",
                  }}
                >
                  {micMuted ? <MicOff size={16} /> : <Mic size={16} />}
                  <span>{micMuted ? "Микрофон выкл" : "Микрофон вкл"}</span>
                </button>
              ) : (
                <button
                  type="button"
                  onMouseDown={handlePttStart}
                  onMouseUp={handlePttEnd}
                  onMouseLeave={() => {
                    if (pttHolding) handlePttEnd();
                  }}
                  className="inline-flex items-center gap-2 px-5 py-2.5 text-sm font-semibold theme-control cursor-pointer select-none"
                  style={{
                    backgroundColor: pttHolding ? "var(--status-warning)" : "var(--accent-primary)",
                    color: "var(--on-accent)",
                  }}
                >
                  <Mic size={16} />
                  <span>{pttHolding ? "Говорите… (отпустите)" : "Удерживайте, чтобы говорить"}</span>
                </button>
              )}

              <button
                type="button"
                disabled={!liveSessionId}
                onClick={() => void handleAttachScreen()}
                className="inline-flex items-center gap-1.5 px-3.5 py-2.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-secondary)",
                }}
              >
                <Camera size={15} />
                <span>Показать экран голосу</span>
              </button>

              <button
                type="button"
                onClick={() => void handleDisconnect()}
                className="inline-flex items-center gap-2 px-4 py-2.5 text-sm font-medium theme-control cursor-pointer"
                style={{ backgroundColor: "var(--status-danger)", color: "var(--on-danger)" }}
              >
                <PhoneOff size={16} />
                <span>Завершить</span>
              </button>
            </>
          )}
        </div>

        <label className="inline-flex items-center gap-2 text-xs cursor-pointer" style={{ color: "var(--text-secondary)" }}>
          <input
            type="checkbox"
            checked={pttMode}
            onChange={(e) => setPttMode(e.target.checked)}
          />
          <span>Режим Push-to-Talk (рация)</span>
        </label>

        {attachedImage && (
          <div className="flex items-center gap-3 p-2 border theme-elevated">
            <img
              src={`data:${attachedImage.image_mime_type};base64,${attachedImage.image_base64}`}
              alt="Экран в Live-сессии"
              className="h-12 w-20 object-cover rounded"
            />
            <span className="text-xs" style={{ color: "var(--text-secondary)" }}>
              Экран прикреплён к текущей голосовой сессии
            </span>
            <button
              type="button"
              onClick={() => void handleClearImage()}
              className="p-1 cursor-pointer"
              style={{ color: "var(--text-muted)" }}
            >
              <Trash2 size={14} />
            </button>
          </div>
        )}

        {error && (
          <div className="text-xs" style={{ color: "var(--status-danger)" }}>
            {error}
          </div>
        )}
      </div>

      <div className="p-4 theme-card space-y-2.5">
        <div className="text-xs font-semibold uppercase tracking-wider" style={{ color: "var(--text-muted)" }}>
          Живая стенограмма
        </div>
        {transcripts.length === 0 ? (
          <div className="text-xs" style={{ color: "var(--text-muted)" }}>
            После подключения здесь появятся реплики и подтверждения выполненных команд.
          </div>
        ) : (
          <div className="space-y-2 max-h-72 overflow-y-auto pr-1">
            {transcripts.map((item) => (
              <div
                key={item.id}
                className="p-2.5 text-xs theme-elevated flex items-start gap-2"
              >
                <span
                  className="font-semibold shrink-0"
                  style={{
                    color:
                      item.source === "user"
                        ? "var(--accent-info)"
                        : item.source === "tool"
                          ? "var(--status-success)"
                          : "var(--accent-primary)",
                  }}
                >
                  {item.source === "user" ? "Вы:" : item.source === "tool" ? "Сервер:" : "Секретарь:"}
                </span>
                <span className="leading-relaxed">{item.text}</span>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
