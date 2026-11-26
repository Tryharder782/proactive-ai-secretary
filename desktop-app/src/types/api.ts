export type RoutingMode = "auto" | "local" | "gcp";
export type ActiveNode = "local" | "gcp" | "offline";

export interface NodeProbe {
  reachable: boolean;
  latency_ms: number | null;
  status_code: number | null;
  error: string | null;
}

export interface RoutingSnapshot {
  mode: RoutingMode;
  active_node: ActiveNode;
  active_base_url: string | null;
  local_health: NodeProbe;
  gcp_health: NodeProbe;
  checked_at_ms: number;
}

export interface AppSettings {
  routing_mode: RoutingMode;
  local_url: string;
  gcp_url: string;
  ui_style: string;
  global_hotkey: string;
  minimize_to_tray: boolean;
  notifications_enabled: boolean;
  focus_pill_auto: boolean;
  autostart_enabled: boolean;
}

export interface CapturedImageResult {
  image_base64: string;
  image_mime_type: "image/jpeg" | "image/png" | "image/webp";
  width: number;
  height: number;
  byte_count: number;
  source_label: string;
}

export interface SystemStatusResponse {
  build: {
    version: string;
    revision: string;
    built_at?: string;
    google_genai_version?: string;
  };
  provider_status: "not_checked";
}

export type TaskCategory = "study_routine" | "study_exam" | "project" | "life";
export type TaskStatus =
  | "pending"
  | "in_progress"
  | "snoozed"
  | "delegated"
  | "completed"
  | "cancelled"
  | "failed_abandoned";
export type EscalationLevel = "soft_push" | "voice_nag" | "fullscreen_lock";

export interface TaskExcuseEntry {
  timestamp: string;
  excuse: string;
  new_scheduled_at: string;
}

export interface TodayTaskItem {
  id: string;
  title: string;
  category: TaskCategory;
  status: TaskStatus;
  scheduled_at_local_iso: string;
  check_in_at_local_iso?: string | null;
  deadline_local_iso?: string | null;
  duration_min: number;
  escalation_level: EscalationLevel;
  snooze_count: number;
  excuse_history: TaskExcuseEntry[];
  fallback_action?: string | null;
  delegatable_to_ai: boolean;
  homework_ready: boolean;
  recurrence_rule?: string | null;
}

export interface OverviewTaskItem extends TodayTaskItem {
  completed_at_local_iso?: string | null;
}

export interface TodayTasksResponse {
  timezone: string;
  current_resistance_level: number;
  tasks: TodayTaskItem[];
}

export interface TasksOverviewResponse {
  timezone: string;
  generated_at_local_iso: string;
  expired_count: number;
  tasks: OverviewTaskItem[];
}

export interface AndroidAlarmDirective {
  task_id: string;
  trigger_at_epoch_ms: number;
  escalation_level: EscalationLevel;
  tts_kick_script: string;
  tts_audio_base64?: string | null;
  auto_open_live_mic: boolean;
  timer_seconds?: number | null;
  category?: string | null;
  duration_min: number;
  has_deadline: boolean;
  task_status: string;
}

export interface TaskLifecycleResponse {
  task_id: string;
  title: string;
  status: TaskStatus;
  completed_at_iso?: string | null;
  cancelled_at_iso?: string | null;
  actual_duration_min?: number | null;
  scheduled_at_iso?: string | null;
  check_in_at_iso?: string | null;
  escalation_level?: EscalationLevel | null;
  delegatable_to_ai?: boolean | null;
  recurrence_rule?: string | null;
  already_terminal: boolean;
  next_occurrence_id?: string | null;
  next_scheduled_at_iso?: string | null;
  alarm_directive?: AndroidAlarmDirective | null;
}

export interface BriefingTaskItem {
  task_id: string;
  title: string;
  category: string;
  status: string;
  scheduled_at_local_iso: string;
  ends_at_local_iso: string;
  duration_min: number;
  escalation_level: EscalationLevel;
  criticality: "ordinary" | "critical";
  recurrence_rule?: string | null;
}

export interface DelegationCandidateItem {
  task_id: string;
  title: string;
  due_iso: string;
}

export interface ScheduleBriefingResponse {
  timezone: string;
  generated_at_local_iso: string;
  in_quiet_hours: boolean;
  nudge_mode: "quiet" | "soft_nudge" | "fullscreen_lock";
  current_task?: BriefingTaskItem | null;
  next_task?: BriefingTaskItem | null;
  free_window_until_next_min?: number | null;
  upcoming_tasks: BriefingTaskItem[];
  delegation_candidates: DelegationCandidateItem[];
  spoken_briefing: string;
}

export interface ScheduleConflictItem {
  task_id: string;
  title: string;
  scheduled_at_iso: string;
  duration_min: number;
}

export interface ScheduleSlotSuggestion {
  start_iso: string;
  end_iso: string;
  note: string;
}

export interface SchedulePlanResponse {
  timezone: string;
  estimated_duration_min: number;
  duration_source: string;
  sleep_window: string;
  sleep_window_conflict: boolean;
  quiet_window_overlap: boolean;
  conflicts: ScheduleConflictItem[];
  recommended_slots: ScheduleSlotSuggestion[];
  proactive_delegation_candidates: DelegationCandidateItem[];
  briefing?: Record<string, unknown> | null;
}

export interface RecurringAnchorItem {
  id: string;
  title: string;
  category: string;
  local_start_hhmm: string;
  duration_min: number;
  recurrence_rule: string;
  escalation_level: EscalationLevel;
  criticality: "ordinary" | "critical";
  location?: string | null;
  notes?: string | null;
  is_active: boolean;
}

export interface SeedAnchorsResponse {
  seeded_count: number;
  materialized_count: number;
  anchors: RecurringAnchorItem[];
}

export interface VoiceTurnRequest {
  voice_transcript: string;
  trigger_source: "text_input" | "assist_overlay";
  previous_interaction_id?: string | null;
  force_deep_planning?: boolean;
  image_base64?: string | null;
  image_mime_type?: "image/jpeg" | "image/png" | "image/webp" | null;
  synthesize_reply_audio?: boolean | null;
}

export interface ActiveSubagentSession {
  subagent_interaction_id: string;
  task_id: string;
  model: string;
  opening_question: string;
  time_limit_min: number;
}

export interface VoiceTurnResponse {
  interaction_id: string;
  spoken_reply: string;
  tts_audio_base64?: string | null;
  executed_actions: Array<Record<string, unknown>>;
  alarm_directive?: AndroidAlarmDirective | null;
  alarm_directives: AndroidAlarmDirective[];
  timer_cancellations: Array<{ task_id: string; end_reason: "cancelled" | "elapsed" }>;
  subagent_session?: ActiveSubagentSession | null;
}

export interface QuestionRequest {
  question: string;
  image_base64?: string | null;
  image_mime_type?: "image/jpeg" | "image/png" | "image/webp" | null;
}

export interface QuestionResponse {
  route: string;
  answer: string;
  model: string;
  kind?: string | null;
  weather: Array<Record<string, unknown>>;
  usage: Record<string, number | null>;
}

export interface ExcuseTriggerRule {
  pattern: string;
  action: string;
}

export interface UserPersonaState {
  identity_summary: {
    preferred_name: string;
    location: string;
    archetype: string;
    communication_style: string;
    language: string;
    study_language: string;
    study_style: string;
    timezone: string;
    core_values: string;
  };
  priority_matrix: {
    study_routine: string;
    study_exam: string;
    project: string;
    life: string;
  };
  daily_routine: {
    sleep_window: string;
    quiet_hours: string[];
    typical_durations_min: Record<string, number>;
    weekly_anchors: string[];
  };
  energy_and_procrastination_patterns: {
    failure_mode: string;
    peak_focus_windows: string[];
    danger_zones: string[];
    excuse_triggers: ExcuseTriggerRule[];
  };
  nudge_preferences: {
    ordinary_tasks: "soft_nudge" | "voice_nag";
    critical_commitments: "soft_nudge" | "voice_nag" | "fullscreen_lock";
    proactive_delegation_offers: boolean;
  };
  current_resistance_level: number;
}

export interface PersonaProfileResponse {
  persona: UserPersonaState;
  compact_char_count: number;
  updated_at_iso?: string | null;
}

export interface StudyMaterialResponse {
  id: string;
  subject_tag: string;
  title: string;
  char_count: number;
  token_estimate: number;
  cache_eligible: boolean;
  created_at_iso: string;
}

export interface StudyMaterialListResponse {
  items: StudyMaterialResponse[];
}

export interface ArtifactFetchResult {
  ready: boolean;
  markdown: string | null;
  status: string;
  attempts: number;
  error_code: string | null;
  message: string | null;
}

export interface StudyMasteryReport {
  status: "completed";
  mastery_score: number;
  weak_spots: string[];
  summary_for_orchestrator: string;
}

export interface StudySessionRecoveryResponse {
  task_id: string;
  status: "in_progress" | "completed";
  subagent_session?: ActiveSubagentSession | null;
  last_answer: string;
  deadline_epoch_ms?: number | null;
  remaining_seconds?: number | null;
  is_completed: boolean;
  final_report?: StudyMasteryReport | null;
}

export interface SubagentTurnResponse {
  subagent_interaction_id: string;
  tutor_reply: string;
  is_completed: boolean;
  final_report?: StudyMasteryReport | null;
}

export interface ConversationEntry {
  id: string;
  createdAtIso: string;
  mode: "assistant" | "question";
  prompt: string;
  reply: string;
  interactionId?: string | null;
  hasImage: boolean;
  actions: Array<Record<string, unknown>>;
  ttsAudioBase64?: string | null;
}
