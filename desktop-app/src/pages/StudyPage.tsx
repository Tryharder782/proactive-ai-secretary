import {
  Award,
  BookOpen,
  Check,
  Copy,
  FileText,
  GraduationCap,
  RefreshCw,
  Send,
  Upload,
} from "lucide-react";
import { useEffect, useMemo, useState, type ChangeEvent } from "react";
import { MarkdownView } from "../components/MarkdownView";
import { tauriApi } from "../lib/tauriBridge";
import type {
  ArtifactFetchResult,
  OverviewTaskItem,
  StudyMaterialResponse,
  StudySessionRecoveryResponse,
} from "../types/api";

interface StudyPageProps {
  hasToken: boolean;
  refreshTrigger: number;
}

export function StudyPage({ hasToken, refreshTrigger }: StudyPageProps) {
  const [subTab, setSubTab] = useState<"materials" | "homework" | "sprint">("materials");
  const [materials, setMaterials] = useState<StudyMaterialResponse[]>([]);
  const [tasks, setTasks] = useState<OverviewTaskItem[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  // Material upload state
  const [subjectTag, setSubjectTag] = useState("");
  const [matTitle, setMatTitle] = useState("");
  const [matContent, setMatContent] = useState("");
  const [savingMat, setSavingMat] = useState(false);

  // Homework viewer state
  const [selectedHwId, setSelectedHwId] = useState<string | null>(null);
  const [artifact, setArtifact] = useState<ArtifactFetchResult | null>(null);
  const [artifactLoading, setArtifactLoading] = useState(false);
  const [copiedMd, setCopiedMd] = useState(false);

  // Exam sprint state
  const [sprint, setSprint] = useState<StudySessionRecoveryResponse | null>(null);
  const [sprintAnswer, setSprintAnswer] = useState("");
  const [sprintBusy, setSprintBusy] = useState(false);

  const loadStudyData = async () => {
    if (!hasToken) return;
    setLoading(true);
    setError(null);
    try {
      const [mats, ov] = await Promise.all([
        tauriApi.listStudyMaterials(),
        tauriApi.getTasksOverview(7, 7),
      ]);
      setMaterials(mats.items);
      setTasks(ov.tasks);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadStudyData();
  }, [hasToken, refreshTrigger]);

  const routineTasks = useMemo(
    () => tasks.filter((t) => t.category === "study_routine" || t.homework_ready || t.delegatable_to_ai),
    [tasks]
  );

  const examTasks = useMemo(
    () => tasks.filter((t) => t.category === "study_exam"),
    [tasks]
  );

  const estimatedTokens = Math.ceil(matContent.trim().length / 4);

  const handleFileUpload = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const text = await file.text();
    if (!matTitle.trim()) {
      setMatTitle(file.name.replace(/\.(md|txt)$/i, ""));
    }
    setMatContent(text);
  };

  const handleSaveMaterial = async () => {
    if (!subjectTag.trim() || !matTitle.trim() || !matContent.trim()) {
      setError("Заполните предмет, название и текст конспекта.");
      return;
    }
    setSavingMat(true);
    setError(null);
    try {
      await tauriApi.upsertStudyMaterial({
        subject_tag: subjectTag.trim(),
        title: matTitle.trim(),
        content: matContent,
      });
      setMatTitle("");
      setMatContent("");
      await loadStudyData();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSavingMat(false);
    }
  };

  const handleOpenArtifact = async (taskId: string) => {
    setSelectedHwId(taskId);
    setArtifactLoading(true);
    setError(null);
    try {
      const res = await tauriApi.getTaskArtifact(taskId);
      setArtifact(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
      setArtifact(null);
    } finally {
      setArtifactLoading(false);
    }
  };

  const handleReviewArtifact = async () => {
    if (!selectedHwId) return;
    setArtifactLoading(true);
    setError(null);
    try {
      await tauriApi.reviewTaskArtifact(selectedHwId);
      await loadStudyData();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setArtifactLoading(false);
    }
  };

  const handleCheckActiveSprint = async (specificTaskId?: string) => {
    setSprintBusy(true);
    setError(null);
    try {
      const rec = specificTaskId
        ? await tauriApi.getStudySession(specificTaskId)
        : await tauriApi.getActiveStudySession();
      setSprint(rec);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSprintBusy(false);
    }
  };

  const handleSendSprintTurn = async (finish: boolean) => {
    if (!sprint?.subagent_session) return;
    if (!finish && !sprintAnswer.trim()) return;
    setSprintBusy(true);
    setError(null);
    try {
      const res = await tauriApi.sendStudyTurn({
        task_id: sprint.task_id,
        subagent_interaction_id: sprint.subagent_session.subagent_interaction_id,
        user_answer: finish ? "" : sprintAnswer.trim(),
        finish_sprint: finish,
      });
      setSprintAnswer("");
      if (res.is_completed) {
        setSprint({
          task_id: sprint.task_id,
          status: "completed",
          subagent_session: null,
          last_answer: "",
          is_completed: true,
          final_report: res.final_report ?? null,
        });
      } else {
        setSprint({
          ...sprint,
          subagent_session: {
            ...sprint.subagent_session,
            subagent_interaction_id: res.subagent_interaction_id,
            opening_question: res.tutor_reply,
          },
        });
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSprintBusy(false);
    }
  };

  return (
    <div className="max-w-6xl mx-auto p-6 space-y-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="editorial-heading text-2xl font-bold">Учёба и конспекты</h1>
          <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
            Материалы для 95% кэширования, черновики домашек и экзаменационные спринты
          </p>
        </div>

        <div className="flex items-center gap-2">
          <div
            className="inline-flex p-0.5 border theme-control"
            style={{ backgroundColor: "var(--bg-surface)", borderColor: "var(--border-subtle)" }}
          >
            {(
              [
                { id: "materials", label: "Конспекты", icon: BookOpen },
                { id: "homework", label: "Черновики ДЗ", icon: FileText },
                { id: "sprint", label: "Спринт", icon: GraduationCap },
              ] as const
            ).map((t) => {
              const Icon = t.icon;
              return (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setSubTab(t.id)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium theme-control cursor-pointer"
                  style={{
                    backgroundColor: subTab === t.id ? "var(--accent-primary)" : "transparent",
                    color: subTab === t.id ? "var(--on-accent)" : "var(--text-secondary)",
                  }}
                >
                  <Icon size={13} />
                  <span>{t.label}</span>
                </button>
              );
            })}
          </div>

          <button
            type="button"
            disabled={loading || !hasToken}
            onClick={() => void loadStudyData()}
            className="p-2 border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-surface)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
            title="Обновить"
          >
            <RefreshCw size={15} className={loading ? "animate-spin" : ""} />
          </button>
        </div>
      </header>

      {error && (
        <div
          className="p-3 text-xs theme-card"
          style={{ borderColor: "var(--status-danger)", color: "var(--status-danger)" }}
        >
          {error}
        </div>
      )}

      {subTab === "materials" && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          <section className="p-5 theme-card space-y-3">
            <div className="flex items-center justify-between">
              <h2 className="text-base font-semibold">Загрузить конспект</h2>
              <label
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs border theme-control cursor-pointer"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-secondary)",
                }}
              >
                <Upload size={13} />
                <span>Файл .md / .txt</span>
                <input
                  type="file"
                  accept=".md,.txt,text/plain,text/markdown"
                  className="hidden"
                  onChange={(e) => void handleFileUpload(e)}
                />
              </label>
            </div>

            <div className="grid grid-cols-2 gap-2.5">
              <input
                type="text"
                value={subjectTag}
                onChange={(e) => setSubjectTag(e.target.value)}
                placeholder="Предмет (напр. Derivatives)"
                className="px-3 py-2 text-xs border outline-none theme-control"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-primary)",
                }}
              />
              <input
                type="text"
                value={matTitle}
                onChange={(e) => setMatTitle(e.target.value)}
                placeholder="Название темы / лекции"
                className="px-3 py-2 text-xs border outline-none theme-control"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-primary)",
                }}
              />
            </div>

            <textarea
              rows={11}
              value={matContent}
              onChange={(e) => setMatContent(e.target.value)}
              placeholder="Вставьте конспект, силлабус или слайды в Markdown…"
              className="w-full p-3 text-xs font-mono border outline-none theme-control resize-y"
              style={{
                backgroundColor: "var(--bg-elevated)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-primary)",
              }}
            />

            <div className="flex items-center justify-between gap-2">
              <div className="text-xs time-value" style={{ color: "var(--text-secondary)" }}>
                ~{estimatedTokens} токенов •{" "}
                <span
                  style={{
                    color:
                      estimatedTokens >= 1024 ? "var(--status-success)" : "var(--status-warning)",
                  }}
                >
                  {estimatedTokens >= 1024
                    ? "Достаточно для Prefix Cache (≥1024)"
                    : "Меньше 1024 токенов для авто-кэша"}
                </span>
              </div>
              <button
                type="button"
                disabled={savingMat || !hasToken}
                onClick={() => void handleSaveMaterial()}
                className="px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
                style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
              >
                {savingMat ? "Сохранение…" : "Сохранить материал"}
              </button>
            </div>
          </section>

          <section className="p-5 theme-card space-y-3">
            <h2 className="text-base font-semibold">
              Загруженные материалы ({materials.length})
            </h2>
            {materials.length === 0 ? (
              <div className="text-sm" style={{ color: "var(--text-muted)" }}>
                Материалы пока не загружены.
              </div>
            ) : (
              <div className="space-y-2.5 max-h-[460px] overflow-y-auto pr-1">
                {materials.map((m) => (
                  <div key={m.id} className="p-3 border theme-elevated space-y-1">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs font-semibold">{m.title}</span>
                      <span
                        className="px-2 py-0.5 text-[10px] theme-chip"
                        style={{
                          backgroundColor: "var(--bg-interactive)",
                          color: m.cache_eligible ? "var(--status-success)" : "var(--text-muted)",
                        }}
                      >
                        {m.cache_eligible ? "Кэш 95%" : `${m.token_estimate} ток.`}
                      </span>
                    </div>
                    <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
                      {m.subject_tag} • {m.char_count} симв. • ~{m.token_estimate} токенов
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>
        </div>
      )}

      {subTab === "homework" && (
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-5">
          <section className="p-4 theme-card space-y-2.5">
            <div className="text-sm font-semibold">Учебные задачи</div>
            {routineTasks.length === 0 ? (
              <div className="text-xs" style={{ color: "var(--text-muted)" }}>
                Нет задач категории «Учёба (рутина)».
              </div>
            ) : (
              <div className="space-y-2 max-h-[500px] overflow-y-auto">
                {routineTasks.map((t) => (
                  <button
                    key={t.id}
                    type="button"
                    onClick={() => void handleOpenArtifact(t.id)}
                    className="w-full p-3 text-left border theme-control cursor-pointer space-y-1"
                    style={{
                      backgroundColor:
                        selectedHwId === t.id ? "var(--bg-interactive)" : "var(--bg-elevated)",
                      borderColor:
                        selectedHwId === t.id ? "var(--accent-primary)" : "var(--border-subtle)",
                    }}
                  >
                    <div className="text-xs font-medium">{t.title}</div>
                    <div className="flex items-center justify-between text-[11px]" style={{ color: "var(--text-muted)" }}>
                      <span>{t.status}</span>
                      {t.homework_ready && (
                        <span style={{ color: "var(--status-success)" }}>Готов черновик</span>
                      )}
                    </div>
                  </button>
                ))}
              </div>
            )}
          </section>

          <section className="lg:col-span-2 p-5 theme-card space-y-3">
            {!selectedHwId ? (
              <div className="text-sm" style={{ color: "var(--text-muted)" }}>
                Выберите задачу слева, чтобы открыть или проверить черновик.
              </div>
            ) : artifactLoading ? (
              <div className="text-sm" style={{ color: "var(--text-secondary)" }}>
                Загрузка черновика…
              </div>
            ) : artifact?.ready && artifact.markdown ? (
              <>
                <div className="flex flex-wrap items-center justify-between gap-2 pb-2 border-b" style={{ borderColor: "var(--border-subtle)" }}>
                  <span className="text-sm font-semibold">Готовый черновик (Markdown)</span>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => {
                        void navigator.clipboard?.writeText(artifact.markdown ?? "").then(() => {
                          setCopiedMd(true);
                          setTimeout(() => setCopiedMd(false), 1500);
                        });
                      }}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs border theme-control cursor-pointer"
                      style={{
                        backgroundColor: "var(--bg-elevated)",
                        borderColor: "var(--border-subtle)",
                        color: "var(--text-secondary)",
                      }}
                    >
                      {copiedMd ? <Check size={13} /> : <Copy size={13} />}
                      <span>{copiedMd ? "Скопировано" : "Копировать"}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleReviewArtifact()}
                      className="px-3.5 py-1.5 text-xs font-semibold theme-control cursor-pointer"
                      style={{ backgroundColor: "var(--status-success)", color: "var(--on-success)" }}
                    >
                      Проверено и готово
                    </button>
                  </div>
                </div>
                <div className="max-h-[500px] overflow-y-auto pr-2">
                  <MarkdownView content={artifact.markdown} />
                </div>
              </>
            ) : (
              <div className="space-y-1 text-sm">
                <div className="font-semibold">Статус черновика: {artifact?.status ?? "не запрошен"}</div>
                <p className="text-xs" style={{ color: "var(--text-secondary)" }}>
                  {artifact?.message ?? "Фоновый воркер ещё не создал черновик для этой задачи."}
                </p>
              </div>
            )}
          </section>
        </div>
      )}

      {subTab === "sprint" && (
        <section className="p-5 theme-card space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-base font-semibold">Изолированный учебный спринт</h2>
              <p className="text-xs" style={{ color: "var(--text-secondary)" }}>
                Восстанавливает активную сессию экзаменационного тьютора с сервера
              </p>
            </div>
            <button
              type="button"
              disabled={sprintBusy || !hasToken}
              onClick={() => void handleCheckActiveSprint()}
              className="px-3.5 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
              style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
            >
              {sprintBusy ? "Проверка…" : "Найти активный спринт"}
            </button>
          </div>

          {examTasks.length > 0 && !sprint && (
            <div className="space-y-2">
              <div className="text-xs" style={{ color: "var(--text-muted)" }}>
                Или проверьте конкретную экзаменационную задачу:
              </div>
              <div className="flex flex-wrap gap-2">
                {examTasks.map((t) => (
                  <button
                    key={t.id}
                    type="button"
                    onClick={() => void handleCheckActiveSprint(t.id)}
                    className="px-3 py-1.5 text-xs border theme-control cursor-pointer"
                    style={{
                      backgroundColor: "var(--bg-elevated)",
                      borderColor: "var(--border-subtle)",
                    }}
                  >
                    {t.title} ({t.status})
                  </button>
                ))}
              </div>
            </div>
          )}

          {sprint?.is_completed && sprint.final_report && (
            <div className="p-4 border theme-elevated space-y-2">
              <div className="flex items-center gap-2 font-semibold text-base" style={{ color: "var(--status-success)" }}>
                <Award size={18} />
                <span>Спринт завершён • Освоение: {sprint.final_report.mastery_score}%</span>
              </div>
              <p className="text-sm">{sprint.final_report.summary_for_orchestrator}</p>
              {sprint.final_report.weak_spots.length > 0 && (
                <div className="text-xs" style={{ color: "var(--text-secondary)" }}>
                  Слабые места: {sprint.final_report.weak_spots.join(", ")}
                </div>
              )}
            </div>
          )}

          {sprint && !sprint.is_completed && sprint.subagent_session && (
            <div className="space-y-3">
              <div className="p-4 border theme-elevated space-y-2">
                <div className="flex justify-between text-xs" style={{ color: "var(--text-muted)" }}>
                  <span>Вопрос тьютора</span>
                  {sprint.remaining_seconds != null && (
                    <span className="time-value">
                      Осталось ~{Math.ceil(sprint.remaining_seconds / 60)} мин
                    </span>
                  )}
                </div>
                <MarkdownView content={sprint.subagent_session.opening_question} />
              </div>

              <textarea
                rows={4}
                value={sprintAnswer}
                onChange={(e) => setSprintAnswer(e.target.value)}
                placeholder="Ваш ответ на вопрос тьютора…"
                className="w-full p-3 text-sm border outline-none theme-control"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-primary)",
                }}
              />

              <div className="flex justify-between gap-2">
                <button
                  type="button"
                  disabled={sprintBusy}
                  onClick={() => void handleSendSprintTurn(true)}
                  className="px-3.5 py-2 text-xs border theme-control cursor-pointer disabled:opacity-50"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--status-warning)",
                    color: "var(--status-warning)",
                  }}
                >
                  Завершить спринт и получить отчёт
                </button>
                <button
                  type="button"
                  disabled={sprintBusy || !sprintAnswer.trim()}
                  onClick={() => void handleSendSprintTurn(false)}
                  className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
                  style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
                >
                  <Send size={13} />
                  <span>Отправить ответ</span>
                </button>
              </div>
            </div>
          )}
        </section>
      )}
    </div>
  );
}
