package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/** Started by exact-alarm delivery or an explicit user action; boot recovery only re-arms alarms. */
class TimerRingingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val refresh = MutableStateFlow(0L)
    private var collector: Job? = null
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        try {
            startForeground(TimerNotifications.FOREGROUND_ID, TimerNotifications.foreground(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (_: RuntimeException) {
            TimerPlayback.unavailable()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        refresh.value += 1
        if (collector == null) collector = scope.launch {
            try {
                combine(EscalationAlarmScheduler.ringingTimers(this@TimerRingingService), refresh) { _, _ -> Unit }
                    .collect {
                        // Admit playback against current durable state while stops/replacements are serialized.
                        EscalationAlarmScheduler.withRingingTimers(this@TimerRingingService) { alarms ->
                            withContext(Dispatchers.Main.immediate) {
                                ensureActive()
                                if (alarms.isEmpty()) {
                                    TimerPlayback.closeAll()
                                    stopForeground(STOP_FOREGROUND_REMOVE)
                                    stopSelfResult(latestStartId)
                                } else {
                                    startForeground(TimerNotifications.FOREGROUND_ID, TimerNotifications.foreground(this@TimerRingingService, alarms),
                                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                                    alarms.forEach { alarm ->
                                        TimerPlayback.begin(alarm.generation) { TimerSoundProvider.create(this@TimerRingingService) }
                                    }
                                    TimerPlayback.retain(alarms.map { it.generation }.toSet())
                                }
                            }
                        }
                    }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                TimerPlayback.unavailable()
                Log.w("Timer", "Timer audio unavailable; its notification remains available")
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        try { TimerPlayback.closeAll() }
        catch (_: RuntimeException) { Log.w("Timer", "Timer audio shutdown could not be confirmed") }
        finally { super.onDestroy() }
    }
}
