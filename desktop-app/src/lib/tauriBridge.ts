import { invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import type {
  AppSettings,
  ArtifactFetchResult,
  CapturedImageResult,
  PersonaProfileResponse,
  QuestionRequest,
  QuestionResponse,
  RecurringAnchorItem,
  RoutingSnapshot,
  ScheduleBriefingResponse,
  SchedulePlanResponse,
  SeedAnchorsResponse,
  StudyMaterialListResponse,
  StudyMaterialResponse,
  StudySessionRecoveryResponse,
  SubagentTurnResponse,
  SystemStatusResponse,
  TaskLifecycleResponse,
  TasksOverviewResponse,
  TodayTasksResponse,
  UserPersonaState,
  VoiceTurnRequest,
  VoiceTurnResponse,
} from "../types/api";

export function isTauriRuntime(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
}

async function call<T>(cmd: string, args?: Record<string, unknown>): Promise<T> {
  if (!isTauriRuntime()) {
    throw new Error(`Команда «${cmd}» доступна только внутри десктопного приложения Tauri.`);
  }
  return invoke<T>(cmd, args);
}

export async function subscribeEvent<T>(
  eventName: string,
  handler: (payload: T) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<T>(eventName, (ev) => handler(ev.payload));
}

export const tauriApi = {
  getAppSettings: () => call<AppSettings>("get_app_settings"),
  saveAppSettings: (settings: AppSettings) => call<AppSettings>("save_app_settings", { settings }),
  syncUiStyle: (style: string) => call<AppSettings>("sync_ui_style", { style }),
  getRegisteredHotkey: () => call<string>("get_registered_hotkey"),
  setGlobalHotkey: (hotkey: string) => call<string>("set_global_hotkey", { hotkey }),

  saveDeviceToken: (token: string) => call<string>("save_device_token", { token }),
  hasDeviceToken: () => call<boolean>("has_device_token"),
  getMaskedDeviceToken: () => call<string | null>("get_masked_device_token"),
  clearDeviceToken: () => call<void>("clear_device_token"),

  probeRouting: () => call<RoutingSnapshot>("probe_routing"),
  getRoutingSnapshot: () => call<RoutingSnapshot>("get_routing_snapshot"),
  getSystemStatus: () => call<SystemStatusResponse>("get_system_status"),

  getBriefing: () => call<ScheduleBriefingResponse>("get_briefing"),
  getTodayTasks: () => call<TodayTasksResponse>("get_today_tasks"),
  getTasksOverview: (daysBack = 7, daysAhead = 7) =>
    call<TasksOverviewResponse>("get_tasks_overview", { daysBack, daysAhead }),
  getSchedulePlan: (params: {
    title?: string;
    category?: string;
    preferredStartIso?: string;
    durationMin?: number;
  }) =>
    call<SchedulePlanResponse>("get_schedule_plan", {
      title: params.title ?? null,
      category: params.category ?? null,
      preferredStartIso: params.preferredStartIso ?? null,
      durationMin: params.durationMin ?? null,
    }),
  getScheduleAnchors: () => call<RecurringAnchorItem[]>("get_schedule_anchors"),
  seedDefaultAnchors: () => call<SeedAnchorsResponse>("seed_default_anchors"),

  startTask: (taskId: string, checkInAfterMin?: number) =>
    call<TaskLifecycleResponse>("start_task", {
      taskId,
      checkInAfterMin: checkInAfterMin ?? null,
    }),
  completeTask: (taskId: string, actualDurationMin?: number, completionNote?: string) =>
    call<TaskLifecycleResponse>("complete_task", {
      taskId,
      actualDurationMin: actualDurationMin ?? null,
      completionNote: completionNote ?? null,
    }),
  snoozeTask: (taskId: string, minutes = 15, reason?: string) =>
    call<TaskLifecycleResponse>("snooze_task", {
      taskId,
      minutes,
      reason: reason ?? null,
    }),
  cancelTask: (taskId: string, reason?: string) =>
    call<TaskLifecycleResponse>("cancel_task", { taskId, reason: reason ?? null }),
  updateTask: (taskId: string, patch: Record<string, unknown>) =>
    call<TaskLifecycleResponse>("update_task", { taskId, patch }),
  stopTimer: (taskId: string, reason: "cancelled" | "elapsed" = "cancelled") =>
    call<{ task_id: string; end_reason: string }>("stop_timer", { taskId, reason }),

  sendVoiceTurn: (payload: VoiceTurnRequest) => call<VoiceTurnResponse>("send_voice_turn", { payload }),
  askQuestion: (payload: QuestionRequest) => call<QuestionResponse>("ask_question", { payload }),

  getPersona: () => call<PersonaProfileResponse>("get_persona"),
  updatePersona: (persona: UserPersonaState) =>
    call<PersonaProfileResponse>("update_persona", { persona }),

  listStudyMaterials: () => call<StudyMaterialListResponse>("list_study_materials"),
  upsertStudyMaterial: (payload: { subject_tag: string; title: string; content: string }) =>
    call<StudyMaterialResponse>("upsert_study_material", { payload }),
  getTaskArtifact: (taskId: string) => call<ArtifactFetchResult>("get_task_artifact", { taskId }),
  reviewTaskArtifact: (taskId: string) =>
    call<{ task_id: string; status: string; reviewed: boolean }>("review_task_artifact", { taskId }),
  getActiveStudySession: () => call<StudySessionRecoveryResponse>("get_active_study_session"),
  getStudySession: (taskId: string) =>
    call<StudySessionRecoveryResponse>("get_study_session", { taskId }),
  sendStudyTurn: (payload: {
    task_id: string;
    subagent_interaction_id: string;
    user_answer: string;
    finish_sprint: boolean;
  }) => call<SubagentTurnResponse>("send_study_turn", { payload }),

  captureScreen: (mode: "primary" | "active_window", hideCommandBarDuringCapture = false) =>
    call<CapturedImageResult>("capture_screen", {
      mode,
      hideCommandBarDuringCapture,
    }),

  liveConnect: (lockedTaskId?: string | null) =>
    call<void>("live_connect", { lockedTaskId: lockedTaskId ?? null }),
  liveSendPcmBase64: (pcmB64: string) => call<void>("live_send_pcm_base64", { pcmB64 }),
  liveSendControl: (payload: Record<string, unknown>) =>
    call<void>("live_send_control", { payload }),
  liveAttachImage: (sessionId: string, imageBase64: string, imageMimeType: string) =>
    call<{ status: string; has_image: boolean; image_bytes: number }>("live_attach_image", {
      sessionId,
      imageBase64,
      imageMimeType,
    }),
  liveClearImage: (sessionId: string) =>
    call<{ status: string; has_image: boolean }>("live_clear_image", { sessionId }),
  liveDisconnect: () => call<void>("live_disconnect"),

  toggleCommandBar: () => call<void>("toggle_command_bar"),
  hideCommandBar: () => call<void>("hide_command_bar"),
  showMainWindow: () => call<void>("show_main_window"),
  showFocusPill: () => call<void>("show_focus_pill"),
  hideFocusPill: () => call<void>("hide_focus_pill"),
  toggleFocusPill: () => call<boolean>("toggle_focus_pill"),
  notifyTasksChanged: () => call<void>("notify_tasks_changed"),
  sendDesktopNotification: (title: string, body: string) =>
    call<void>("send_desktop_notification", { title, body }),
  setAutostartEnabled: (enabled: boolean) => call<boolean>("set_autostart_enabled", { enabled }),
  isAutostartEnabled: () => call<boolean>("is_autostart_enabled"),
};
