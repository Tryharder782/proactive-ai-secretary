@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.datastore.dataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.util.UUID

private val Context.alarmDataStore by dataStore(fileName = "escalation-alarms.json", serializer = AlarmLedgerSerializer)

// =============================================================================
// 1. EXACT ALARM SCHEDULER (`AlarmManager.setExactAndAllowWhileIdle` / AlarmClock)
//    Arms the 3-stage Escalation Engine ("Пинок под зад") on Android 17
// =============================================================================

object EscalationAlarmScheduler {
    const val ACTION_TRIGGER_ESCALATION = "ai.lifemanager.escalator.ACTION_TRIGGER_ESCALATION"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_GENERATION = "extra_generation"
    const val EXTRA_STAGE = "extra_stage"
    const val EXTRA_ESCALATION_LEVEL = "extra_escalation_level"
    const val EXTRA_TTS_KICK_SCRIPT = "extra_tts_kick_script"
    const val EXTRA_TTS_AUDIO_PATH = "extra_tts_audio_path"
    const val EXTRA_AUTO_OPEN_MIC = "extra_auto_open_mic"
    const val EXTRA_PLAYBACK_KEY = "extra_playback_key"
    const val EXTRA_TASK_CATEGORY = "extra_task_category"
    const val EXTRA_DURATION_MIN = "extra_duration_min"
    const val EXTRA_HAS_DEADLINE = "extra_has_deadline"
    const val EXTRA_TASK_STATUS = "extra_task_status"

    private val storageMutex = Mutex()
    @Volatile private var coordinator: AlarmCoordinator? = null

    private fun coordinator(context: Context): AlarmCoordinator = coordinator ?: synchronized(this) {
        coordinator ?: AlarmCoordinator(context.applicationContext.alarmDataStore,
            AndroidAlarmPlatform(context.applicationContext)).also { coordinator = it }
    }

    suspend fun scheduleFromDirective(context: Context, directive: AndroidAlarmDirective) = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            scheduleLocked(context, directive)
        }
    }

    suspend fun replaceIfCurrent(context: Context, directive: AndroidAlarmDirective, expectedGeneration: String?,
        beforeCommit: () -> Unit = {}): StoredAlarm? = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            beforeCommit()
            if (coordinator(context).current(directive.taskId)?.generation != expectedGeneration) return@withLock null
            scheduleLocked(context, directive, beforeCommit)
        }
    }

    private suspend fun scheduleLocked(context: Context, directive: AndroidAlarmDirective, beforeCommit: () -> Unit = {}): StoredAlarm {
        beforeCommit()
        val generation = UUID.randomUUID().toString()
        val audio = AlarmAudioFiles(context.applicationContext)
        val audioName = try { audio.save(generation, directive.ttsAudioBase64) } catch (_: Exception) {
            Log.w("Escalation", "Alarm audio unavailable; retaining a text reminder")
            null
        }
        val alarm = StoredAlarm(directive.copy(ttsAudioBase64 = null), generation, audioName)
        try { coordinator(context).schedule(alarm, beforeCommit) }
        finally { withContext(NonCancellable) { collectAudio(context) } }
        return alarm
    }

    suspend fun scheduleFromJson(context: Context, directiveJson: JSONObject) = scheduleFromDirective(
        context, BackendJson.format.decodeFromString<AndroidAlarmDirective>(directiveJson.toString())
    )

    suspend fun restore(context: Context) = withContext(Dispatchers.IO) {
        try { storageMutex.withLock { coordinator(context).restore(); collectAudio(context) } }
        finally { ai.lifemanager.escalator.timers.TimerSyncJob.schedule(context) }
    }

    suspend fun deliver(context: Context, taskId: String, generation: String, stage: Int): Boolean =
        withContext(Dispatchers.IO) { storageMutex.withLock { coordinator(context).deliver(taskId, generation, stage) } }

    suspend fun cancel(context: Context, taskId: String, generation: String, beforeCommit: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            beforeCommit()
            coordinator(context).cancel(taskId, generation, beforeCommit).also { collectAudio(context) }
        }
    }

    suspend fun cancelForTask(context: Context, taskId: String, beforeCommit: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            beforeCommit()
            val manager = coordinator(context)
            val current = manager.current(taskId)
            if (current != null) {
                manager.cancel(taskId, current.generation, beforeCommit).also { collectAudio(context) }
            } else {
                EscalationNotifications.dismissByTaskId(context, taskId)
                false
            }
        }
    }

    suspend fun current(context: Context, taskId: String): StoredAlarm? = coordinator(context).current(taskId)

    suspend fun listAlarms(context: Context): Map<String, StoredAlarm> = withContext(Dispatchers.IO) {
        storageMutex.withLock { coordinator(context).listAlarms() }
    }

    suspend fun cancelAll(context: Context): Int = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            val appContext = context.applicationContext
            val cancelled = coordinator(appContext).cancelAll()
            runCatching {
                appContext.getSystemService(NotificationManager::class.java)?.cancelAll()
            }
            collectAudio(appContext)
            cancelled
        }
    }

    suspend fun snapshotGenerations(context: Context): Map<String, String> = withContext(Dispatchers.IO) {
        storageMutex.withLock { context.applicationContext.alarmDataStore.data.first().alarms.mapValues { it.value.generation } }
    }

    fun ringingTimers(context: Context): Flow<List<StoredAlarm>> = context.applicationContext.alarmDataStore.data.map { ledger ->
        ledger.alarms.values.filter { it.directive.timerSeconds != null && it.completedStage == 0 }
    }

    suspend fun withRingingTimers(context: Context, block: suspend (List<StoredAlarm>) -> Unit) = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            block(context.applicationContext.alarmDataStore.data.first().alarms.values
                .filter { it.directive.timerSeconds != null && it.completedStage == 0 })
        }
    }

    suspend fun stopTimerSignal(context: Context, taskId: String, generation: String): Boolean = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            val current = coordinator(context).current(taskId)
            currentCoroutineContext().ensureActive()
            if (current == null) {
                ai.lifemanager.escalator.timers.TimerNotifications.dismissIdentity(context, taskId, generation)
                return@withLock false
            }
            if (current?.generation != generation || current.directive.timerSeconds == null || current.completedStage != 0) return@withLock false
            // Once admitted, finish both durable removal and local sound/notification cleanup even if the UI closes.
            withContext(NonCancellable) {
                try { coordinator(context).stopTimer(taskId, generation, reason = "elapsed", onlyRinging = true).also { collectAudio(context) } }
                finally { ai.lifemanager.escalator.timers.TimerSyncJob.schedule(context) }
            }
        }
    }

    suspend fun applyTimerCancellation(context: Context, taskId: String, beforeCommit: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            beforeCommit()
            withContext(NonCancellable) {
                try { coordinator(context).stopTimer(taskId, serverConfirmed = true, beforeCommit = beforeCommit).also { collectAudio(context) } }
                finally { ai.lifemanager.escalator.timers.TimerSyncJob.schedule(context) }
            }
        }
    }

    suspend fun pendingTimerStops(context: Context) = coordinator(context).pendingTimerStops()
    suspend fun acknowledgeTimerStop(context: Context, taskId: String) = coordinator(context).acknowledgeTimerStop(taskId)

    internal suspend fun ifCurrent(context: Context, taskId: String, generation: String, block: suspend (StoredAlarm) -> Unit): Boolean =
        coordinator(context).ifCurrent(taskId, generation, block)

    private suspend fun collectAudio(context: Context) {
        val names = context.applicationContext.alarmDataStore.data.first().alarms.values.mapNotNull { it.audioFileName }.toSet()
        AlarmAudioFiles(context.applicationContext).collect(names)
    }
}
