package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.StoredAlarm
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.timers.*
import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class TimerExpiryDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)!!

    private suspend fun await(condition: suspend () -> Boolean) = withTimeout(10000) {
        while (!condition()) delay(30)
    }

    private suspend fun seed(task: String = UUID.randomUUID().toString()): StoredAlarm {
        EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(task,
            System.currentTimeMillis() + 1200, EscalationLevel.SOFT_PUSH, "Таймер завершён: Чай", autoOpenLiveMic = false, timerSeconds = 1))
        return EscalationAlarmScheduler.current(context, task)!!
    }

    @Test fun exactAlarmOpensDismissibleTimerScreenAndStopClearsSoundAndNotification() = runBlocking {
        withSound { sounds, tasks ->
            val alarm = seed().also { tasks.add(it.taskId) }
            await { manager.activeNotifications.any { it.tag == alarm.taskId && it.id == TimerNotifications.ALERT_ID } && sounds.any { it.starts.get() > 0 } }
            val notice = manager.activeNotifications.single { it.tag == alarm.taskId && it.id == TimerNotifications.ALERT_ID }.notification
            assertNull(notice.fullScreenIntent)
            assertEquals("Таймер завершён", notice.extras.getString("android.title"))
            notice.contentIntent.send()
            await { text("Время вышло") != null && text("Остановить сигнал") != null }
            assertNull(text("Начать полный спринт"))
            instrumentation.waitForIdleSync()
            instrumentation.uiAutomation.waitForIdle(300, 3000)
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                File(context.cacheDir, "timer-expiry-preview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            val node = text("Остановить сигнал")!!
            var clickable = node
            while (!clickable.isClickable && clickable.parent != null) clickable = clickable.parent
            assertTrue(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { text("Сигнал этого таймера остановлен") != null }
            assertNull(EscalationAlarmScheduler.current(context, alarm.taskId))
            await { manager.activeNotifications.none { it.tag == alarm.taskId } && sounds.all { it.closes.get() > 0 } }
            assertFalse(EscalationAlarmScheduler.deliver(context, alarm.taskId, alarm.generation, 0))
            EscalationAlarmScheduler.restore(context)
            assertNull(EscalationAlarmScheduler.current(context, alarm.taskId))
            var opened: TimerExpiryActivity? = null
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<TimerExpiryActivity>().single()
                opened = activity
                activity.onBackPressedDispatcher.onBackPressed()
            }
            await {
                var visible = true
                instrumentation.runOnMainSync {
                    visible = opened in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                }
                !visible
            }
        }
    }

    @Test fun serviceRecoveryAndStaleStopKeepTheCurrentTimerGeneration() = runBlocking {
        withSound { sounds, tasks ->
            val first = seed().also { tasks.add(it.taskId) }
            await { sounds.any { it.starts.get() > 0 } }
            context.stopService(Intent(context, TimerRingingService::class.java))
            await { sounds.first().closes.get() > 0 }
            assertEquals(0, EscalationAlarmScheduler.current(context, first.taskId)!!.completedStage)
            EscalationAlarmScheduler.restore(context)
            await { sounds.size >= 2 && sounds.last().starts.get() > 0 }
            val replacement = seed(first.taskId)
            assertFalse(EscalationAlarmScheduler.stopTimerSignal(context, first.taskId, first.generation))
            assertEquals(replacement.generation, EscalationAlarmScheduler.current(context, first.taskId)!!.generation)
            await { EscalationAlarmScheduler.current(context, first.taskId)?.completedStage == 0 &&
                manager.activeNotifications.any { it.tag == first.taskId && it.id == TimerNotifications.ALERT_ID } }
            val current = manager.activeNotifications.single { it.tag == first.taskId && it.id == TimerNotifications.ALERT_ID }.notification
            current.actions.single().actionIntent.send()
            await { EscalationAlarmScheduler.current(context, first.taskId) == null }
            await { sounds.all { it.closes.get() > 0 } }
        }
    }

    @Test fun localTimerStopCannotCancelAStudyReminder() = runBlocking {
        val task = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(task,
                System.currentTimeMillis() + 60000, EscalationLevel.FULLSCREEN_LOCK, "Учёба", autoOpenLiveMic = false))
            val study = EscalationAlarmScheduler.current(context, task)!!
            assertFalse(EscalationAlarmScheduler.stopTimerSignal(context, task, study.generation))
            assertEquals(study.generation, EscalationAlarmScheduler.current(context, task)!!.generation)
        } finally {
            EscalationAlarmScheduler.current(context, task)?.let { EscalationAlarmScheduler.cancel(context, task, it.generation) }
        }
    }

    @Test fun nativeAlarmAudioStartsAndReleasesOnExplicitOptIn() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("nativeTimerAudio") == "true")
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val alarm = seed()
        try {
            await { TimerPlayback.status.value == TimerSignalStatus.PLAYING &&
                manager.activeNotifications.any { it.tag == alarm.taskId && it.id == TimerNotifications.ALERT_ID } }
            assertTrue(EscalationAlarmScheduler.stopTimerSignal(context, alarm.taskId, alarm.generation))
            await { TimerPlayback.status.value == TimerSignalStatus.STOPPED }
            assertNull(EscalationAlarmScheduler.current(context, alarm.taskId))
        } finally {
            EscalationAlarmScheduler.current(context, alarm.taskId)?.let { EscalationAlarmScheduler.cancel(context, alarm.taskId, it.generation) }
        }
    }

    private suspend fun withSound(block: suspend (CopyOnWriteArrayList<FakeSound>, MutableSet<String>) -> Unit) {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val original = TimerSoundProvider.create
        val sounds = CopyOnWriteArrayList<FakeSound>()
        val tasks = mutableSetOf<String>()
        TimerSoundProvider.create = { FakeSound().also(sounds::add) }
        try { block(sounds, tasks) }
        finally {
            tasks.forEach { task -> EscalationAlarmScheduler.current(context, task)?.let { EscalationAlarmScheduler.cancel(context, task, it.generation) } }
            context.stopService(Intent(context, TimerRingingService::class.java))
            await { sounds.all { it.closes.get() > 0 } }
            TimerSoundProvider.create = original
        }
    }

    private fun text(value: String): AccessibilityNodeInfo? {
        instrumentation.uiAutomation.clearCache()
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == value) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        return find(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private class FakeSound : TimerSound {
        val starts = AtomicInteger()
        val closes = AtomicInteger()
        override fun start(): Boolean { starts.incrementAndGet(); return true }
        override fun close() { closes.incrementAndGet() }
    }
}
