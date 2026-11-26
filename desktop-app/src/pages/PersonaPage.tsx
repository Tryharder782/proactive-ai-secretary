import { Anchor, Plus, RefreshCw, Save, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";
import { tauriApi } from "../lib/tauriBridge";
import type {
  PersonaProfileResponse,
  RecurringAnchorItem,
  UserPersonaState,
} from "../types/api";

interface PersonaPageProps {
  hasToken: boolean;
}

const RESISTANCE_LABELS: Record<number, string> = {
  1: "1 — Очень мягкий",
  2: "2 — Дружелюбный",
  3: "3 — Сбалансированный",
  4: "4 — Настойчивый",
  5: "5 — Жёсткий контроль",
};

export function PersonaPage({ hasToken }: PersonaPageProps) {
  const [profile, setProfile] = useState<PersonaProfileResponse | null>(null);
  const [draft, setDraft] = useState<UserPersonaState | null>(null);
  const [anchors, setAnchors] = useState<RecurringAnchorItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [seeding, setSeeding] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const [newDurKey, setNewDurKey] = useState("");
  const [newDurVal, setNewDurVal] = useState("30");

  const loadAll = async () => {
    if (!hasToken) return;
    setLoading(true);
    setError(null);
    try {
      const [p, anc] = await Promise.all([
        tauriApi.getPersona(),
        tauriApi.getScheduleAnchors(),
      ]);
      setProfile(p);
      setDraft(structuredClone(p.persona));
      setAnchors(anc);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadAll();
  }, [hasToken]);

  const handleSave = async () => {
    if (!draft) return;
    setSaving(true);
    setError(null);
    setMessage(null);
    try {
      const saved = await tauriApi.updatePersona(draft);
      setProfile(saved);
      setDraft(structuredClone(saved.persona));
      setMessage(`Профиль сохранён (размер: ${saved.compact_char_count} символов).`);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSaving(false);
    }
  };

  const handleSeedAnchors = async () => {
    setSeeding(true);
    setError(null);
    setMessage(null);
    try {
      const res = await tauriApi.seedDefaultAnchors();
      setAnchors(res.anchors);
      setMessage(
        `Якоря синхронизированы: ${res.seeded_count} (материализовано: ${res.materialized_count}).`
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSeeding(false);
    }
  };

  const estimatedChars = draft ? JSON.stringify(draft).length : 0;

  return (
    <div className="max-w-5xl mx-auto p-6 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="editorial-heading text-2xl font-bold">Профиль секретаря</h1>
          <p className="text-sm mt-0.5" style={{ color: "var(--text-secondary)" }}>
            Layer 1 `UserPersonaState` — управляет тоном, приоритетами, сном и якорями
          </p>
        </div>

        <div className="flex items-center gap-2">
          <span
            className="px-3 py-1.5 text-xs border theme-chip time-value"
            style={{
              backgroundColor: "var(--bg-surface)",
              borderColor: "var(--border-subtle)",
              color: estimatedChars > 2400 ? "var(--status-warning)" : "var(--text-secondary)",
            }}
          >
            Промпт-блок: {estimatedChars} симв.
            {profile ? ` (сохранено: ${profile.compact_char_count})` : ""}
          </span>

          <button
            type="button"
            disabled={loading || !hasToken}
            onClick={() => void loadAll()}
            className="p-2 border theme-control cursor-pointer disabled:opacity-50"
            style={{
              backgroundColor: "var(--bg-surface)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-secondary)",
            }}
          >
            <RefreshCw size={15} className={loading ? "animate-spin" : ""} />
          </button>

          <button
            type="button"
            disabled={saving || !draft || !hasToken}
            onClick={() => void handleSave()}
            className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-semibold theme-control cursor-pointer disabled:opacity-50"
            style={{ backgroundColor: "var(--accent-primary)", color: "var(--on-accent)" }}
          >
            <Save size={14} />
            <span>{saving ? "Сохранение…" : "Сохранить профиль"}</span>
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

      {message && (
        <div
          className="p-3 text-xs theme-card"
          style={{ borderColor: "var(--status-success)", color: "var(--status-success)" }}
        >
          {message}
        </div>
      )}

      {draft && (
        <div className="space-y-5 text-xs">
          <section className="p-5 theme-card space-y-4">
            <h2 className="text-base font-semibold">Личность и тон общения</h2>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Имя в обращении
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.preferred_name}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        preferred_name: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Часовой пояс (IANA)
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.timezone}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        timezone: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control time-value"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Город / локация
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.location}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        location: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Язык учёбы (study_language)
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.study_language}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        study_language: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div className="md:col-span-2">
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Архетип и цель
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.archetype}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        archetype: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div className="md:col-span-2">
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Стиль общения секретаря
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.communication_style}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        communication_style: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div className="md:col-span-2">
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Ключевые ценности (core_values)
                </label>
                <input
                  type="text"
                  value={draft.identity_summary.core_values}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      identity_summary: {
                        ...draft.identity_summary,
                        core_values: e.target.value,
                      },
                    })
                  }
                  className="w-full px-3 py-2 text-sm border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>
            </div>
          </section>

          <section className="p-5 theme-card space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="text-base font-semibold">Строгость и Nudge-предпочтения</h2>
              <span className="font-semibold" style={{ color: "var(--accent-primary)" }}>
                {RESISTANCE_LABELS[draft.current_resistance_level] ??
                  `Уровень ${draft.current_resistance_level}`}
              </span>
            </div>

            <input
              type="range"
              min={1}
              max={5}
              step={1}
              value={draft.current_resistance_level}
              onChange={(e) =>
                setDraft({ ...draft, current_resistance_level: Number(e.target.value) })
              }
              className="w-full accent-[var(--accent-primary)] cursor-pointer"
            />

            <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Обычные задачи
                </label>
                <select
                  value={draft.nudge_preferences.ordinary_tasks}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      nudge_preferences: {
                        ...draft.nudge_preferences,
                        ordinary_tasks: e.target.value as "soft_nudge" | "voice_nag",
                      },
                    })
                  }
                  className="w-full px-3 py-2 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                >
                  <option value="soft_nudge">Мягкое напоминание</option>
                  <option value="voice_nag">Голосовое напоминание</option>
                </select>
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Критичные дедлайны
                </label>
                <select
                  value={draft.nudge_preferences.critical_commitments}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      nudge_preferences: {
                        ...draft.nudge_preferences,
                        critical_commitments: e.target.value as
                          | "soft_nudge"
                          | "voice_nag"
                          | "fullscreen_lock",
                      },
                    })
                  }
                  className="w-full px-3 py-2 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                >
                  <option value="soft_nudge">Мягкое</option>
                  <option value="voice_nag">Голос</option>
                  <option value="fullscreen_lock">Полноэкранный замок</option>
                </select>
              </div>

              <label className="flex items-center gap-2 pt-5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={draft.nudge_preferences.proactive_delegation_offers}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      nudge_preferences: {
                        ...draft.nudge_preferences,
                        proactive_delegation_offers: e.target.checked,
                      },
                    })
                  }
                />
                <span>Проактивно предлагать черновики ДЗ</span>
              </label>
            </div>
          </section>

          <section className="p-5 theme-card space-y-4">
            <h2 className="text-base font-semibold">Ритм дня, сон и типичные длительности</h2>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Окно сна (защищено планировщиком)
                </label>
                <input
                  type="text"
                  value={draft.daily_routine.sleep_window}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      daily_routine: { ...draft.daily_routine, sleep_window: e.target.value },
                    })
                  }
                  className="w-full px-3 py-2 border outline-none theme-control time-value"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Тихие часы (через запятую)
                </label>
                <input
                  type="text"
                  value={draft.daily_routine.quiet_hours.join(", ")}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      daily_routine: {
                        ...draft.daily_routine,
                        quiet_hours: e.target.value
                          .split(",")
                          .map((s) => s.trim())
                          .filter(Boolean)
                          .slice(0, 6),
                      },
                    })
                  }
                  className="w-full px-3 py-2 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Пиковые окна фокуса (по одному в строке)
                </label>
                <textarea
                  rows={3}
                  value={draft.energy_and_procrastination_patterns.peak_focus_windows.join("\n")}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      energy_and_procrastination_patterns: {
                        ...draft.energy_and_procrastination_patterns,
                        peak_focus_windows: e.target.value
                          .split("\n")
                          .map((s) => s.trim())
                          .filter(Boolean)
                          .slice(0, 6),
                      },
                    })
                  }
                  className="w-full p-2.5 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>

              <div>
                <label className="block mb-1" style={{ color: "var(--text-secondary)" }}>
                  Недельные якоря в профиле (по одному в строке)
                </label>
                <textarea
                  rows={3}
                  value={draft.daily_routine.weekly_anchors.join("\n")}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      daily_routine: {
                        ...draft.daily_routine,
                        weekly_anchors: e.target.value
                          .split("\n")
                          .map((s) => s.trim())
                          .filter(Boolean)
                          .slice(0, 8),
                      },
                    })
                  }
                  className="w-full p-2.5 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-primary)",
                  }}
                />
              </div>
            </div>

            <div className="space-y-2 pt-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
              <div className="font-semibold" style={{ color: "var(--text-secondary)" }}>
                Типичные длительности дел (минут)
              </div>
              <div className="flex flex-wrap gap-2">
                {Object.entries(draft.daily_routine.typical_durations_min).map(([k, v]) => (
                  <div
                    key={k}
                    className="flex items-center gap-2 px-3 py-1.5 border theme-elevated"
                  >
                    <span className="font-mono">{k}</span>
                    <input
                      type="number"
                      min={1}
                      max={480}
                      value={v}
                      onChange={(e) =>
                        setDraft({
                          ...draft,
                          daily_routine: {
                            ...draft.daily_routine,
                            typical_durations_min: {
                              ...draft.daily_routine.typical_durations_min,
                              [k]: Math.max(1, Number(e.target.value) || 1),
                            },
                          },
                        })
                      }
                      className="w-16 px-1.5 py-0.5 border rounded bg-transparent time-value"
                      style={{ borderColor: "var(--border-subtle)" }}
                    />
                    <button
                      type="button"
                      onClick={() => {
                        const copy = { ...draft.daily_routine.typical_durations_min };
                        delete copy[k];
                        setDraft({
                          ...draft,
                          daily_routine: { ...draft.daily_routine, typical_durations_min: copy },
                        });
                      }}
                      className="cursor-pointer"
                      style={{ color: "var(--text-muted)" }}
                    >
                      <Trash2 size={13} />
                    </button>
                  </div>
                ))}
              </div>

              <div className="flex items-center gap-2 pt-1">
                <input
                  type="text"
                  value={newDurKey}
                  onChange={(e) => setNewDurKey(e.target.value)}
                  placeholder="Ключ (напр. commute)"
                  className="px-2.5 py-1.5 border outline-none theme-control"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                  }}
                />
                <input
                  type="number"
                  min={1}
                  max={480}
                  value={newDurVal}
                  onChange={(e) => setNewDurVal(e.target.value)}
                  className="w-20 px-2.5 py-1.5 border outline-none theme-control time-value"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                  }}
                />
                <button
                  type="button"
                  onClick={() => {
                    const key = newDurKey.trim();
                    const num = Math.max(1, Number(newDurVal) || 30);
                    if (!key) return;
                    setDraft({
                      ...draft,
                      daily_routine: {
                        ...draft.daily_routine,
                        typical_durations_min: {
                          ...draft.daily_routine.typical_durations_min,
                          [key]: num,
                        },
                      },
                    });
                    setNewDurKey("");
                  }}
                  className="inline-flex items-center gap-1 px-3 py-1.5 border theme-control cursor-pointer"
                  style={{
                    backgroundColor: "var(--bg-elevated)",
                    borderColor: "var(--border-subtle)",
                  }}
                >
                  <Plus size={13} />
                  <span>Добавить</span>
                </button>
              </div>
            </div>
          </section>

          <section className="p-5 theme-card space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Anchor size={16} style={{ color: "var(--accent-primary)" }} />
                <h2 className="text-base font-semibold">
                  Регулярные якоря в базе ({anchors.length})
                </h2>
              </div>
              <button
                type="button"
                disabled={seeding || !hasToken}
                onClick={() => void handleSeedAnchors()}
                className="px-3 py-1.5 text-xs border theme-control cursor-pointer disabled:opacity-50"
                style={{
                  backgroundColor: "var(--bg-elevated)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-secondary)",
                }}
              >
                {seeding ? "Синхронизация…" : "Восстановить базовые якоря"}
              </button>
            </div>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-2">
              {anchors.map((a) => (
                <div key={a.id} className="p-2.5 border theme-elevated flex justify-between gap-2">
                  <div>
                    <div className="font-medium">{a.title}</div>
                    <div className="text-[11px] time-value" style={{ color: "var(--text-muted)" }}>
                      {a.recurrence_rule} • {a.local_start_hhmm} • {a.duration_min} мин
                    </div>
                  </div>
                  <span className="text-[11px]" style={{ color: "var(--text-secondary)" }}>
                    {a.escalation_level}
                  </span>
                </div>
              ))}
            </div>
          </section>
        </div>
      )}
    </div>
  );
}
