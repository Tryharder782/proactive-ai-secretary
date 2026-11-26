import {
  CheckCircle2,
  Clock,
  Play,
  RefreshCw,
  Search,
  Settings,
  Sparkles,
  Trash2,
  Volume2,
  VolumeX,
} from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { AssistantComposer, type ComposerSubmitData } from "../components/AssistantComposer";
import { DeadlineConfirmModal } from "../components/DeadlineConfirmModal";
import { MarkdownView } from "../components/MarkdownView";
import { playWavBase64, speakRussianText, stopSpokenAudio } from "../lib/audioEngine";
import { extractLocalTimeHHMM, requiresDeadlineConfirmation } from "../lib/taskOrganizer";
import { tauriApi } from "../lib/tauriBridge";
import type {
  ConversationEntry,
  ScheduleBriefingResponse,
  TodayTaskItem,
} from "../types/api";

const FEED_STORAGE_KEY = "secretary_desktop_feed_v1";

function loadTodayFeed(): ConversationEntry[] {
  try {
    const raw = localStorage.getItem(FEED_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as ConversationEntry[];
    if (!Array.isArray(parsed)) return [];
    const todayKey = new Date().toISOString().slice(0, 10);
    return parsed.filter((e) => e.createdAtIso?.slice(0, 10) === todayKey).slice(0, 60);
  } catch {
    return [];
  }
}

function saveTodayFeed(entries: ConversationEntry[]): void {
  try {
    const compact = entries.slice(0, 60).map((e) => ({
      ...e,
      ttsAudioBase64: null,
    }));
    localStorage.setItem(FEED_STORAGE_KEY, JSON.stringify(compact));
  } catch {
    // ignore storage quota errors
  }
}

function getGreetingForHour(hour: number): string {
  if (hour >= 5 && hour < 12) return "Доброе утро";
  if (hour >= 12 && hour < 18) return "Добрый день";
  if (hour >= 18 && hour < 23) return "Добрый вечер";
  return "Ночной фокус";
}

interface DashboardPageProps {
  hasToken: boolean;
  onOpenSettings: () => void;
  refreshTrigger: number;
}

export function DashboardPage({
  hasToken,
  onOpenSettings,
  refreshTrigger,
}: DashboardPageProps) {
  const [briefing, setBriefing] = useState<ScheduleBriefingResponse | null>(null);
  const [todayTasks, setTodayTasks] = useState<TodayTaskItem[]>([]);
  const [loadingBriefing, setLoadingBriefing] = useState(false);
  const [briefingError, setBriefingError] = useState<string | null>(null);
  const [feed, setFeed] = useState<ConversationEntry[]>(() => loadTodayFeed());
  const [searchQuery, setSearchQuery] = useState("");
  const [interactionId, setInteractionId] = useState<string | null>(null);
  const [speakingId, setSpeakingId] = useState<string | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [confirmTask, setConfirmTask] = useState<TodayTaskItem | null>(null);
  const [nowClock, setNowClock] = useState(() => new Date());

  useEffect(() => {
    const timer = setInterval(() => setNowClock(new Date()), 15_000);
    return () => clearInterval(timer);
  }, []);

  const loadData = async () => {
    if (!hasToken) {
      setBriefing(null);
      setTodayTasks([]);
      return;
    }
    setLoadingBriefing(true);
    setBriefingError(null);
    try {
      const [br, td] = await Promise.all([tauriApi.getBriefing(), tauriApi.getTodayTasks()]);
      setBriefing(br);
      setTodayTasks(td.tasks);
    } catch (err) {
      setBriefingError(err instanceof Error ? err.message : String(err));
    } finally {
      setLoadingBriefing(false);
    }
  };

  useEffect(() => {
    void loadData();
  }, [hasToken, refreshTrigger]);

  const spotlightBriefing = briefing?.current_task ?? briefing?.next_task ?? null;
  const spotlightFullTask = useMemo(() => {
    if (!spotlightBriefing) return null;
    return todayTasks.find((t) => t.id === spotlightBriefing.task_id) ?? null;
  }, [spotlightBriefing, todayTasks]);

  const filteredFeed = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return feed;
    return feed.filter(
      (item) =>
        item.prompt.toLowerCase().includes(q) || item.reply.toLowerCase().includes(q)
    );
  }, [feed, searchQuery]);

  const handleComposerSubmit = async (data: ComposerSubmitData) => {
    if (data.mode === "question") {
      const res = await tauriApi.askQuestion({
        question: data.text,
        image_base64: data.image?.image_base64 ?? null,
        image_mime_type: data.image?.image_mime_type ?? null,
      });
      const entry: ConversationEntry = {
        id: crypto.randomUUID(),
        createdAtIso: new Date().toISOString(),
        mode: "question",
        prompt: data.text || "Что на этом изображении?",
        reply: res.answer,
        hasImage: Boolean(data.image),
        actions: [],
      };
      const next = [entry, ...feed];
      setFeed(next);
      saveTodayFeed(next);
      return;
    }

    const res = await tauriApi.sendVoiceTurn({
      voice_transcript: data.text,
      trigger_source: "text_input",
      previous_interaction_id: interactionId,
      force_deep_planning: data.deepPlanning,
      image_base64: data.image?.image_base64 ?? null,
      image_mime_type: data.image?.image_mime_type ?? null,
      synthesize_reply_audio: data.synthesizeTts ? true : false,
    });
    setInteractionId(res.interaction_id);

    if (data.synthesizeTts && res.tts_audio_base64) {
      void playWavBase64(res.tts_audio_base64).catch(() => {});
    }

    const entry: ConversationEntry = {
      id: crypto.randomUUID(),
      createdAtIso: new Date().toISOString(),
      mode: "assistant",
      prompt: data.text || "Посмотри на прикреплённый снимок",
      reply: res.spoken_reply,
      interactionId: res.interaction_id,
      hasImage: Boolean(data.image),
      actions: res.executed_actions,
      ttsAudioBase64: res.tts_audio_base64 ?? null,
    };
    const next = [entry, ...feed];
    setFeed(next);
    saveTodayFeed(next);

    if (res.executed_actions.length > 0) {
      await loadData();
    }
  };

  const handleStartSpotlight = async () => {
    if (!spotlightBriefing) return;
    setActionBusy(true);
    try {
      await tauriApi.startTask(spotlightBriefing.task_id);
      await loadData();
    } finally {
      setActionBusy(false);
    }
  };

  const handleSnoozeSpotlight = async () => {
    if (!spotlightBriefing) return;
    setActionBusy(true);
    try {
      await tauriApi.snoozeTask(spotlightBriefing.task_id, 15, "Отложено с пульта ПК");
      await loadData();
    } finally {
      setActionBusy(false);
    }
  };

  const handleCompleteSpotlightClick = async () => {
    if (!spotlightBriefing) return;
    if (spotlightFullTask && requiresDeadlineConfirmation(spotlightFullTask)) {
      setConfirmTask(spotlightFullTask);
      return;
    }
    setActionBusy(true);
    try {
      await tauriApi.completeTask(spotlightBriefing.task_id);
      await loadData();
    } finally {
      setActionBusy(false);
    }
  };

  const handleToggleSpeak = (id: string, text: string, wav?: string | null) => {
    if (speakingId === id) {
      stopSpokenAudio();
      setSpeakingId(null);
      return;
    }
    setSpeakingId(id);
    speakRussianText(text, wav, () => setSpeakingId((cur) => (cur === id ? null : cur)));
  };

  const nudgeLabel =
    briefing?.nudge_mode === "fullscreen_lock"
      ? "Критический приоритет"
      : briefing?.nudge_mode === "quiet"
        ? "Тихие часы"
        : "Рабочий ритм";

  const clockHHMM = `${String(nowClock.getHours()).padStart(2, "0")}:${String(
    nowClock.getMinutes()
  ).padStart(2, "0")}`;

  return (
    <div className="max-w-5xl mx-auto p-6 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="editorial-heading text-2xl font-bold">{getGreetingForHour(nowClock.getHours())}</h1>
          <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
            Текущий фокус, свободные окна и прямой диалог с Секретарём
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          <div className="px-3 py-1.5 text-sm font-semibold glass-pill glass-elevated time-value">
            {clockHHMM}
          </div>
          <button
            type="button"
            disabled={loadingBriefing || !hasToken}
            onClick={() => void loadData()}
            className="inline-flex items-center gap-2 px-3.5 py-2 text-xs font-medium glass-btn-secondary cursor-pointer disabled:opacity-50"
          >
            <RefreshCw size={14} className={loadingBriefing ? "animate-spin" : ""} />
            <span>Обновить сводку</span>
          </button>
        </div>
      </header>

      {!hasToken && (
        <div
          className="p-5 glass-panel-strong flex flex-wrap items-center justify-between gap-4"
          style={{ borderColor: "var(--accent-primary)", boxShadow: "var(--glass-shadow), var(--accent-glow)" }}
        >
          <div className="space-y-1">
            <div className="font-semibold text-base">Подключите токен устройства</div>
            <p className="text-sm" style={{ color: "var(--text-secondary)" }}>
              Чтобы загрузить задачи и общаться с сервером, укажите свой device token в разделе «Настройки». Токен будет надёжно сохранён в Windows Credential Manager.
            </p>
          </div>
          <button
            type="button"
            onClick={onOpenSettings}
            className="inline-flex items-center gap-2 px-4 py-2.5 text-sm font-semibold glass-btn-primary cursor-pointer"
          >
            <Settings size={16} />
            <span>Открыть Настройки</span>
          </button>
        </div>
      )}

      {hasToken && (
        <section className="grid grid-cols-1 lg:grid-cols-3 gap-4">
          {/* Bento Focus Spotlight Card */}
          <div className="lg:col-span-2 p-5 glass-panel-strong flex flex-col justify-between gap-4 relative overflow-hidden">
            <div
              aria-hidden="true"
              className="absolute -top-16 -right-16 w-48 h-48 rounded-full pointer-events-none"
              style={{ background: "radial-gradient(circle, var(--orb-1) 0%, transparent 72%)", filter: "blur(36px)" }}
            />

            <div className="flex items-start justify-between gap-3 relative z-10">
              <div className="space-y-1.5">
                <div className="flex flex-wrap items-center gap-2">
                  <span
                    className="px-2.5 py-0.5 text-[11px] font-medium glass-pill border"
                    style={{
                      backgroundColor: "var(--glass-elevated)",
                      color:
                        briefing?.nudge_mode === "fullscreen_lock"
                          ? "var(--status-danger)"
                          : "var(--accent-primary)",
                      borderColor: "var(--glass-border-strong)",
                    }}
                  >
                    {nudgeLabel}
                  </span>
                  {briefing?.free_window_until_next_min != null && (
                    <span
                      className="px-2.5 py-0.5 text-[11px] glass-pill time-value border"
                      style={{
                        backgroundColor: "var(--glass-elevated)",
                        borderColor: "var(--glass-border)",
                        color: "var(--text-secondary)",
                      }}
                    >
                      Свободное окно: {briefing.free_window_until_next_min} мин
                    </span>
                  )}
                </div>

                <h2 className="editorial-heading text-xl font-bold mt-2">
                  {spotlightBriefing
                    ? spotlightBriefing.title
                    : loadingBriefing
                      ? "Загрузка плана…"
                      : "На ближайшее время активных задач нет"}
                </h2>

                {spotlightBriefing && (
                  <div
                    className="text-xs time-value flex flex-wrap gap-3"
                    style={{ color: "var(--text-secondary)" }}
                  >
                    <span>
                      {extractLocalTimeHHMM(spotlightBriefing.scheduled_at_local_iso)}–
                      {extractLocalTimeHHMM(spotlightBriefing.ends_at_local_iso)} (
                      {spotlightBriefing.duration_min} мин)
                    </span>
                    {spotlightFullTask?.status === "in_progress" &&
                      spotlightFullTask.check_in_at_local_iso && (
                        <span style={{ color: "var(--accent-primary)" }}>
                          • Проверка {extractLocalTimeHHMM(spotlightFullTask.check_in_at_local_iso)}
                        </span>
                      )}
                  </div>
                )}
              </div>

              {briefing?.spoken_briefing && (
                <button
                  type="button"
                  onClick={() => handleToggleSpeak("briefing", briefing.spoken_briefing)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs glass-btn-secondary cursor-pointer shrink-0"
                  style={{
                    color: speakingId === "briefing" ? "var(--accent-primary)" : undefined,
                  }}
                >
                  {speakingId === "briefing" ? <VolumeX size={14} /> : <Volume2 size={14} />}
                  <span>{speakingId === "briefing" ? "Стоп" : "Озвучить"}</span>
                </button>
              )}
            </div>

            {briefingError && (
              <div className="text-xs relative z-10" style={{ color: "var(--status-danger)" }}>
                {briefingError}
              </div>
            )}

            {briefing?.spoken_briefing && !briefingError && (
              <p
                className="text-sm leading-relaxed relative z-10"
                style={{ color: "var(--text-secondary)" }}
              >
                {briefing.spoken_briefing}
              </p>
            )}

            {spotlightBriefing && (
              <div className="flex flex-wrap items-center gap-2 pt-1 relative z-10">
                {spotlightFullTask?.status !== "in_progress" && (
                  <button
                    type="button"
                    disabled={actionBusy}
                    onClick={() => void handleStartSpotlight()}
                    className="inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-semibold glass-btn-primary cursor-pointer disabled:opacity-50"
                  >
                    <Play size={14} />
                    <span>Начал</span>
                  </button>
                )}

                <button
                  type="button"
                  disabled={actionBusy}
                  onClick={() => void handleCompleteSpotlightClick()}
                  className="inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-semibold glass-btn-success cursor-pointer disabled:opacity-50"
                >
                  <CheckCircle2 size={14} />
                  <span>Сделал</span>
                </button>

                <button
                  type="button"
                  disabled={actionBusy}
                  onClick={() => void handleSnoozeSpotlight()}
                  className="inline-flex items-center gap-1.5 px-3 py-2 text-xs glass-btn-secondary cursor-pointer disabled:opacity-50"
                >
                  <Clock size={14} />
                  <span>+15 мин</span>
                </button>
              </div>
            )}
          </div>

          {/* Right: Frosted Next-Up Timeline Rail */}
          <div className="p-5 glass-panel space-y-3">
            <div
              className="text-xs font-semibold uppercase tracking-wider"
              style={{ color: "var(--text-muted)" }}
            >
              Дальше по расписанию
            </div>
            {briefing?.upcoming_tasks?.length ? (
              <div className="space-y-2.5">
                {briefing.upcoming_tasks.slice(0, 4).map((item) => (
                  <div
                    key={item.task_id}
                    className="p-2.5 glass-elevated flex items-center justify-between gap-2"
                  >
                    <div className="min-w-0">
                      <div className="text-xs font-medium truncate">{item.title}</div>
                      <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
                        {extractLocalTimeHHMM(item.scheduled_at_local_iso)} • {item.duration_min} мин
                      </div>
                    </div>
                    {item.criticality === "critical" && (
                      <span
                        className="w-2 h-2 rounded-full shrink-0"
                        style={{
                          backgroundColor: "var(--status-danger)",
                          boxShadow: "0 0 8px var(--status-danger)",
                        }}
                        title="Критичная задача"
                      />
                    )}
                  </div>
                ))}
              </div>
            ) : (
              <div className="text-xs" style={{ color: "var(--text-muted)" }}>
                Окно на ближайшие часы свободно.
              </div>
            )}
          </div>
        </section>
      )}

      <AssistantComposer
        interactionId={interactionId}
        onResetSession={() => setInteractionId(null)}
        onSubmit={handleComposerSubmit}
      />

      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Sparkles size={16} style={{ color: "var(--accent-primary)" }} />
            <h2 className="editorial-heading text-base font-semibold">
              Лента ответов за сегодня ({feed.length})
            </h2>
          </div>

          <div className="flex items-center gap-2">
            <div className="flex items-center gap-2 px-3 py-1.5 glass-input">
              <Search size={14} style={{ color: "var(--text-muted)" }} />
              <input
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Поиск по ответам дня…"
                className="bg-transparent text-xs outline-none w-44"
                style={{ color: "var(--text-primary)" }}
              />
            </div>

            {feed.length > 0 && (
              <button
                type="button"
                onClick={() => {
                  setFeed([]);
                  saveTodayFeed([]);
                }}
                className="p-2 glass-btn-secondary cursor-pointer"
                title="Очистить локальную ленту"
              >
                <Trash2 size={14} />
              </button>
            )}
          </div>
        </div>

        {filteredFeed.length === 0 ? (
          <div className="p-6 text-center text-sm glass-panel" style={{ color: "var(--text-muted)" }}>
            {feed.length === 0
              ? "Пока нет сообщений за сегодня. Напиши запрос или нажми глобальный хоткей, чтобы спросить про экран."
              : "Ничего не найдено по вашему запросу."}
          </div>
        ) : (
          <div className="space-y-3">
            {filteredFeed.map((entry) => (
              <article key={entry.id} className="p-4 glass-panel space-y-3">
                <div className="flex items-start justify-between gap-3">
                  <div className="space-y-1 min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className="px-2.5 py-0.5 text-[11px] font-medium glass-pill border"
                        style={{
                          backgroundColor: "var(--glass-elevated)",
                          borderColor: "var(--glass-border)",
                          color:
                            entry.mode === "question"
                              ? "var(--accent-info)"
                              : "var(--accent-primary)",
                        }}
                      >
                        {entry.mode === "question" ? "Быстрый вопрос" : "Секретарь"}
                      </span>
                      {entry.hasImage && (
                        <span
                          className="px-2.5 py-0.5 text-[11px] glass-pill border"
                          style={{
                            backgroundColor: "var(--glass-elevated)",
                            borderColor: "var(--glass-border)",
                            color: "var(--text-secondary)",
                          }}
                        >
                          Со снимком экрана
                        </span>
                      )}
                      <span className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
                        {extractLocalTimeHHMM(entry.createdAtIso)}
                      </span>
                    </div>
                    <div className="text-sm font-medium">{entry.prompt}</div>
                  </div>

                  <button
                    type="button"
                    onClick={() =>
                      handleToggleSpeak(entry.id, entry.reply, entry.ttsAudioBase64)
                    }
                    className="inline-flex items-center gap-1 px-2.5 py-1 text-xs glass-btn-secondary cursor-pointer shrink-0"
                    style={{
                      color: speakingId === entry.id ? "var(--accent-primary)" : undefined,
                    }}
                  >
                    {speakingId === entry.id ? <VolumeX size={13} /> : <Volume2 size={13} />}
                    <span>{speakingId === entry.id ? "Стоп" : "Озвучить"}</span>
                  </button>
                </div>

                <div className="p-3.5 glass-elevated">
                  <MarkdownView content={entry.reply} />
                </div>

                {entry.actions.length > 0 && (
                  <div className="flex flex-wrap gap-1.5">
                    {entry.actions.map((act, idx) => (
                      <span
                        key={idx}
                        className="px-2.5 py-1 text-[11px] font-mono glass-pill border"
                        style={{
                          backgroundColor: "var(--glass-elevated)",
                          borderColor: "var(--glass-border)",
                          color: "var(--status-success)",
                        }}
                      >
                        ✓ {String(act.tool ?? "action")}
                      </span>
                    ))}
                  </div>
                )}
              </article>
            ))}
          </div>
        )}
      </section>

      <DeadlineConfirmModal
        task={confirmTask}
        busy={actionBusy}
        onCancel={() => setConfirmTask(null)}
        onConfirm={async (actualMin, note) => {
          if (!confirmTask) return;
          setActionBusy(true);
          try {
            await tauriApi.completeTask(confirmTask.id, actualMin, note);
            setConfirmTask(null);
            await loadData();
          } finally {
            setActionBusy(false);
          }
        }}
      />
    </div>
  );
}
