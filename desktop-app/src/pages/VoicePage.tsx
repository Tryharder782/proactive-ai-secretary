import { LiveVoicePanel } from "../components/LiveVoicePanel";

interface VoicePageProps {
  hasToken: boolean;
  onTasksMutated: () => void;
}

export function VoicePage({ hasToken, onTasksMutated }: VoicePageProps) {
  return (
    <div className="max-w-4xl mx-auto p-6 space-y-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="editorial-heading text-2xl font-bold">Голос Live</h1>
          <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
            Дуплексный голосовой канал Gemini Live с поддержкой перебивания, Push-to-Talk и показа экрана
          </p>
        </div>
        <span
          className="px-3 py-1 text-[11px] glass-pill border time-value"
          style={{
            backgroundColor: "var(--glass-elevated)",
            borderColor: "var(--glass-border)",
            color: "var(--text-secondary)",
          }}
        >
          16kHz ↑ / 24kHz ↓
        </span>
      </header>
      <LiveVoicePanel hasToken={hasToken} onTasksMutated={onTasksMutated} />
    </div>
  );
}
