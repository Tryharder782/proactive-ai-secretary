package ai.lifemanager.escalator

import ai.lifemanager.escalator.live.AndroidLiveAudio
import ai.lifemanager.escalator.live.AudioOutputEvent
import ai.lifemanager.escalator.live.LiveAudioDevice
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import kotlinx.coroutines.runBlocking
import android.app.ActivityManager
import android.content.Intent
import ai.lifemanager.escalator.voice.QuickAssistOverlayActivity
import androidx.test.core.app.ActivityScenario
import android.media.AudioManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import android.os.Build
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Real OS-created VoiceInteractionSession, no Activity host, provider connection or audio transmission. */
@RunWith(AndroidJUnit4::class)
class VoiceCapturePolicyDeviceTest {
    @Test fun systemBoundVoiceWindowOwnsUsableForegroundCaptureAndReleasesItOnHide() {
        assumeTrue("Role-switching policy test is emulator-only", Build.HARDWARE in setOf("ranchu", "goldfish"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val packageName = context.packageName
        val previousFactory = LiveClientProvider.factory
        val device = AtomicReference<LiveAudioDevice>()
        val rendered = AtomicBoolean()
        val started = AtomicBoolean()
        val closed = AtomicBoolean()
        val failure = AtomicReference<Throwable>()
        fun shell(command: String): String = instrumentation.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText().trim()
        }
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 15000
            while (SystemClock.uptimeMillis() < deadline) { if (condition()) return; SystemClock.sleep(50) }
            fail("Voice foreground/capture condition timed out")
        }
        fun closeWindow(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.text?.contains("Закрыть оверлей") == true) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            return (0 until node.childCount).any { closeWindow(node.getChild(it)) }
        }
        val oldRole = shell("cmd role get-role-holders android.app.role.ASSISTANT")
        val oldVoice = shell("settings get secure voice_interaction_service")
        val oldAssistant = shell("settings get secure assistant")
        try {
            instrumentation.runOnMainSync {
                LiveClientProvider.factory = { _, _, allowed ->
                    object : LiveConnection {
                        override fun start() {
                            try {
                                check(allowed())
                                val audio = AndroidLiveAudio(allowed)
                                device.set(audio)
                                audio.setOutputObserver {
                                    if (it.kind == AudioOutputEvent.Kind.FIRST_RENDER) rendered.set(true)
                                    if (it.kind == AudioOutputEvent.Kind.FAILED) failure.set(IllegalStateException(it.source))
                                }
                                audio.start({}, { failure.set(IllegalStateException(audio.inputFailureReason() ?: "Native audio failure")) })
                                audio.play(ByteArray(48000)) // Real background-service playback, silence only.
                            } catch (error: Throwable) { failure.set(error) }
                            finally { started.set(true) }
                        }
                        override fun close() {
                            device.getAndSet(null)?.let { it.close(); runBlocking { it.awaitClosed() } }
                            closed.set(true)
                        }
                    }
                }
            }
            shell("cmd role add-role-holder --user 0 android.app.role.ASSISTANT $packageName")
            // Instrumentation/package updates force-stop the target; unstop it without keeping an Activity host.
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(packageName)).use { }
            waitFor { shell("settings get secure voice_interaction_service").contains(packageName) }
            // The shell's direct show API requires a signature permission; exercise the actual assist key.
            shell("input keyevent 219")
            waitFor { started.get() }
            assertNull("Native capture failed", failure.get())
            val activityManager = context.getSystemService(ActivityManager::class.java)
            @Suppress("DEPRECATION")
            fun foreground() = activityManager.getRunningServices(100).any {
                it.service.className.endsWith("ProactiveVoiceSessionService") && it.foreground
            }
            waitFor { foreground() }
            val audio = context.getSystemService(AudioManager::class.java)
            waitFor { audio.activeRecordingConfigurations.isNotEmpty() && audio.activeRecordingConfigurations.none { it.isClientSilenced } }
            waitFor { rendered.get() || failure.get() != null }
            assertNull("Native foreground capture/playback failed", failure.get())
            waitFor { closeWindow(instrumentation.uiAutomation.rootInActiveWindow) }
            waitFor { closed.get() && !foreground() }
        } finally {
            closeWindow(instrumentation.uiAutomation.rootInActiveWindow)
            instrumentation.runOnMainSync {
                device.getAndSet(null)?.let { it.close(); runBlocking { it.awaitClosed() } }
            }
            shell("cmd role remove-role-holder --user 0 android.app.role.ASSISTANT $packageName")
            if (oldRole.isNotBlank()) oldRole.lines().filter { it.isNotBlank() }.forEach {
                shell("cmd role add-role-holder --user 0 android.app.role.ASSISTANT $it")
            }
            for ((name, value) in listOf("voice_interaction_service" to oldVoice, "assistant" to oldAssistant)) {
                if (value == "null" || value.isBlank()) shell("settings delete secure $name")
                else shell("settings put secure $name $value")
            }
            instrumentation.runOnMainSync { LiveClientProvider.factory = previousFactory }
        }
    }
}
