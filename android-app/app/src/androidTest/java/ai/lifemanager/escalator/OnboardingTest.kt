package ai.lifemanager.escalator

import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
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
class OnboardingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings = OnboardingSettings(context)

    @Test
    fun launcherRendersChecklistWithoutRequestingAccessAndRecreates() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitUntil { findText("Настройка ассистента") != null }
            assertEquals(context.packageName, instrumentation.uiAutomation.rootInActiveWindow.packageName.toString())
            val current = settings.read()
            assertNotNull(findText(context.getString(R.string.setup_progress,
                current.count { it.status == SetupItem.Status.GRANTED }, current.size)))
            scenario.recreate()
            waitUntil { findText("Настройка ассистента") != null }
            scenario.onActivity { assertFalse(it.isFinishing) }
        }
    }

    @Test
    fun statusesReflectActualSystemCapabilitiesAndDeclaredNetworkPermission() {
        val state = settings.read().associate { it.capability to it.status }
        fun assertStatus(capability: SetupCapability, granted: Boolean) {
            assertEquals(if (granted) SetupItem.Status.GRANTED else SetupItem.Status.NEEDS_ACTION, state[capability])
        }
        assertStatus(SetupCapability.MICROPHONE, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val notifications = context.getSystemService(NotificationManager::class.java)
        assertStatus(SetupCapability.NOTIFICATIONS, notifications.areNotificationsEnabled() &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        assertStatus(SetupCapability.EXACT_ALARMS, context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        assertStatus(SetupCapability.FULL_SCREEN, notifications.canUseFullScreenIntent())
        assertStatus(SetupCapability.BATTERY, context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName))
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            assertStatus(SetupCapability.ASSISTANT, roles.isRoleHeld(RoleManager.ROLE_ASSISTANT))
        } else assertEquals(SetupItem.Status.UNAVAILABLE, state[SetupCapability.ASSISTANT])
        val permissions = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        if (Build.VERSION.SDK_INT >= 37 && Manifest.permission.ACCESS_LOCAL_NETWORK in permissions) {
            assertStatus(SetupCapability.LOCAL_NETWORK, context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED)
            assertEquals(Manifest.permission.ACCESS_LOCAL_NETWORK, settings.runtimePermission(SetupCapability.LOCAL_NETWORK))
        } else {
            assertFalse(state.containsKey(SetupCapability.LOCAL_NETWORK))
            assertNull(settings.runtimePermission(SetupCapability.LOCAL_NETWORK))
        }
    }

    @Test
    fun settingsIntentsUsePublicActionsAndOwnPackage() {
        val alarm = settings.settingsIntent(SetupCapability.EXACT_ALARMS)
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, alarm.action)
        assertEquals("package:${context.packageName}", alarm.dataString)
        val fullScreen = settings.settingsIntent(SetupCapability.FULL_SCREEN)
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, fullScreen.action)
        assertEquals(alarm.data, fullScreen.data)
        val notifications = settings.settingsIntent(SetupCapability.NOTIFICATIONS)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, notifications.action)
        assertEquals(context.packageName, notifications.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        for (capability in listOf(SetupCapability.MICROPHONE, SetupCapability.LOCAL_NETWORK)) {
            val details = settings.settingsIntent(capability)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
            assertEquals(alarm.data, details.data)
        }
        val battery = settings.settingsIntent(SetupCapability.BATTERY)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, battery.action)
        assertNull(battery.data)
        assertNull(settings.runtimePermission(SetupCapability.BATTERY))
        val assistant = settings.settingsIntent(SetupCapability.ASSISTANT)
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, assistant.action)
        assertNotNull(context.packageManager.resolveActivity(assistant, 0))
    }

    @Test
    fun assistantPickerCanBeOpenedAndCancelledWithoutChangingRole() {
        val roles = context.getSystemService(RoleManager::class.java)
        assumeTrue(roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT))
        val originallyHeld = roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val button = if (originallyHeld) context.getString(R.string.setup_change, context.getString(R.string.setup_assistant))
                else context.getString(R.string.setup_assistant_action)
            scrollToAndClick(button)
            waitUntil { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let { it != context.packageName } == true }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitUntil { findText(button) != null }
            assertEquals(originallyHeld, roles.isRoleHeld(RoleManager.ROLE_ASSISTANT))
            scenario.onActivity { assertFalse(it.isFinishing) }
        }
    }

    @Test
    fun batterySettingsRoundTripRefreshesStatusOnResume() {
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        val power = context.getSystemService(PowerManager::class.java)
        val originallyIgnored = power.isIgnoringBatteryOptimizations(context.packageName)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val button = if (originallyIgnored) context.getString(R.string.setup_change, context.getString(R.string.setup_battery))
                    else context.getString(R.string.setup_battery_action)
                scrollToAndClick(button)
                waitUntil { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let { it != context.packageName } == true }
                val operation = if (originallyIgnored) "-" else "+"
                shell("cmd deviceidle whitelist $operation${context.packageName}")
                waitUntil { power.isIgnoringBatteryOptimizations(context.packageName) != originallyIgnored }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                val expectedButton = if (originallyIgnored) context.getString(R.string.setup_battery_action)
                    else context.getString(R.string.setup_change, context.getString(R.string.setup_battery))
                waitUntil { findText(expectedButton) != null }
                scenario.onActivity { assertFalse(it.isFinishing) }
            }
        } finally {
            shell("cmd deviceidle whitelist ${if (originallyIgnored) "+" else "-"}${context.packageName}")
        }
    }

    @Test
    fun shareTextIntentOpensStudyMaterialsScreenAndSavesMaterial() {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            setPackage(context.packageName)
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Компьютерные сети")
            putExtra(Intent.EXTRA_TITLE, "Билеты BGP")
            putExtra(Intent.EXTRA_TEXT, "BGP использует TCP порт 179.")
        }
        val resolved = context.packageManager.queryIntentActivities(shareIntent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(resolved.any { it.activityInfo.name == MainActivity::class.java.name })

        MainActivity.restClientFactory = {
            BackendOrchestratorRestClient(
                baseUrl = "https://example.test",
                deviceToken = "test-device-token",
                callFactory = Call.Factory { request ->
                    val body = if (request.method == "POST") {
                        """{"id":"mat-1","subject_tag":"Компьютерные сети","title":"Билеты BGP","char_count":5000,"token_estimate":1250,"cache_eligible":true,"created_at_iso":"2026-11-07T14:00:00Z"}"""
                    } else {
                        """{"items":[]}"""
                    }
                    immediateJsonCall(request, body)
                }
            )
        }
        try {
            ActivityScenario.launch<MainActivity>(shareIntent).use {
                waitUntil { findText("Учебные конспекты") != null }
                waitUntil { findText("Компьютерные сети") != null }
                waitUntil { findText("Билеты BGP") != null }
                var saveButton = findText("Сохранить конспект")
                while (saveButton != null && !saveButton.isClickable) saveButton = saveButton.parent
                assertNotNull(saveButton)
                assertTrue(saveButton!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitUntil { findNode(instrumentation.uiAutomation.rootInActiveWindow) { it.text?.toString()?.contains("95% кеш активен") == true } != null }
            }
        } finally {
            MainActivity.restClientFactory = null
        }
    }

    private fun immediateJsonCall(request: Request, json: String): Call = object : Call {
        override fun request(): Request = request
        override fun execute(): Response = buildResponse()
        override fun enqueue(responseCallback: Callback) {
            responseCallback.onResponse(this, buildResponse())
        }
        override fun cancel() = Unit
        override fun isExecuted(): Boolean = true
        override fun isCanceled(): Boolean = false
        override fun clone(): Call = this
        override fun timeout(): Timeout = Timeout.NONE
        private fun buildResponse(): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun findText(text: String): AccessibilityNodeInfo? {
        // Refresh recycled Compose nodes instead of scrolling against a cached viewport.
        instrumentation.uiAutomation.clearCache()
        return findNode(instrumentation.uiAutomation.rootInActiveWindow) { it.text?.toString() == text }
    }

    private fun findNode(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (matches(node)) return node
        for (index in 0 until node.childCount) findNode(node.getChild(index), matches)?.let { return it }
        return null
    }

    private fun scrollToAndClick(text: String) {
        waitUntil { findText(context.getString(R.string.setup_title)) != null }
        for (attempt in 0 until 12) {
            var node = findText(text)
            if (node != null) {
                while (node != null && !node.isClickable) node = node.parent
                assertNotNull(node)
                assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                return
            }
            val list = findNode(instrumentation.uiAutomation.rootInActiveWindow) { it.isScrollable }
            assertNotNull(list)
            list!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            // Accessibility scrolling animates; observe the settled viewport before scrolling again.
            SystemClock.sleep(500)
        }
        fail("Setup action not found: $text")
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Setup did not reach the expected state")
    }
}
