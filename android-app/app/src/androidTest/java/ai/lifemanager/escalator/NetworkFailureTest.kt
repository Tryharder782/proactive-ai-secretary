package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import android.Manifest
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkFailureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation

    @Test
    fun airplaneModeShowsNetworkFailureAndKeepsLockScreenOpen() {
        // Opt-in: temporarily disconnect only the test emulator, never an owner's real phone.
        assumeTrue(InstrumentationRegistry.getArguments().getString("networkFailureSmoke") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        val context = instrumentation.targetContext
        val airplaneMode = shell("cmd connectivity airplane-mode").trim()
        val wifiOn = shell("settings get global wifi_on").trim().toIntOrNull() in listOf(1, 2)
        val audio = context.getSystemService(AudioManager::class.java)
        val alarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        automation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_NETWORK_STATE)
        try {
            shell("cmd connectivity airplane-mode enable")
            shell("svc wifi disable")
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            waitUntil("Emulator must be fully offline before any request") {
                connectivity.activeNetwork == null && connectivity.allNetworks.isEmpty()
            }
            automation.dropShellPermissionIdentity()
            val intent = Intent(context, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, "9af8cb4d-b7c3-4078-9b85-3799633097aa")
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
                .putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, "Проверка связи")
            ActivityScenario.launch<FullScreenLockActivity>(intent).use { scenario ->
                var button: AccessibilityNodeInfo? = null
                waitUntil("Sprint button must be visible") {
                    button = nodeWithText("Начать полный спринт")
                    button != null
                }
                while (button != null && !button!!.isClickable) button = button!!.parent
                assertNotNull(button)
                assertTrue(button!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitUntil("Network error must be visible instead of a crash or false success") {
                    nodeWithText("Не удалось получить ответ сервера") != null
                }
                scenario.onActivity { assertFalse(it.isFinishing) }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                waitUntil("Back must keep the intervention open") {
                    nodeWithText("Смахнуть не выйдет") != null
                }
                scenario.onActivity { assertFalse(it.isFinishing) }
            }
        } finally {
            shell("cmd connectivity airplane-mode ${if (airplaneMode == "enabled") "enable" else "disable"}")
            shell("svc wifi ${if (wifiOn) "enable" else "disable"}")
            audio.setStreamVolume(AudioManager.STREAM_ALARM, alarmVolume, 0)
            automation.dropShellPermissionIdentity()
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun nodeWithText(text: String): AccessibilityNodeInfo? = findText(automation.rootInActiveWindow, text)

    private fun findText(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.contains(text) == true) return node
        for (index in 0 until node.childCount) {
            findText(node.getChild(index), text)?.let { return it }
        }
        return null
    }

    private fun waitUntil(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 20000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail(message)
    }
}
