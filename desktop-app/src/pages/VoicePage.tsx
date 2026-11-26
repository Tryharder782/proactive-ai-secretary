import { LiveVoicePanel } from "../components/LiveVoicePanel";

interface VoicePageProps {
  hasToken: boolean;
  onTasksMutated: () => void;
}

export function VoicePage({ hasToken, onTasksMutated }: VoicePageProps) {
  return (
    <div className="max-w-4xl mx-auto p-6 space-y-5">
      <header>
        <h1 className="editorial-heading text-2xl font-bold">Голос Live</h1>
        <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
          Дуплексный голосовой канал Gemini Live с поддержкой перебивания, Push-to-Talk и показа экрана
        </p>
      </header>
      <LiveVoicePanel hasToken={hasToken} onTasksMutated={onTasksMutated} />
    </div>
  );
}
