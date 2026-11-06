package ai.lifemanager.escalator

import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.onboarding.SetupScreen
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val settings by lazy { OnboardingSettings(this) }
    private val requestedPermissions by lazy { getSharedPreferences("setup_permissions", MODE_PRIVATE) }
    private val items = mutableStateOf<List<SetupItem>>(emptyList())
    private val busy = mutableStateOf(false)
    private val message = mutableStateOf<String?>(null)
    private val rationale = mutableStateOf<SetupCapability?>(null)

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        busy.value = false
        refresh()
        message.value = getString(if (granted) R.string.setup_permission_granted else R.string.setup_permission_denied)
    }
    private val settingsRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refresh()
        setContent {
            SetupScreen(items.value, busy.value, message.value, rationale.value,
                onAction = ::configure,
                onRefresh = ::refresh,
                onConfirmRationale = {
                    val capability = rationale.value
                    rationale.value = null
                    capability?.let { settings.runtimePermission(it)?.let(::requestPermission) }
                },
                onDismissRationale = { rationale.value = null }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        lifecycleScope.launch {
            try {
                EscalationAlarmScheduler.restore(applicationContext)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message.value = getString(R.string.setup_alarm_recovery_failed)
            }
        }
    }

    private fun refresh() { items.value = settings.read() }

    private fun configure(capability: SetupCapability) {
        if (busy.value) return
        message.value = null
        val current = settings.read().firstOrNull { it.capability == capability } ?: return
        if (current.status == SetupItem.Status.UNAVAILABLE) return
        val permission = settings.runtimePermission(capability)
        if (permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            openSettings(settings.settingsIntent(capability))
        } else if (shouldShowRequestPermissionRationale(permission)) {
            rationale.value = capability
        } else if (requestedPermissions.getBoolean(permission, false)) {
            // A previous request no longer offers a dialog; only an explicit tap opens app settings.
            openSettings(settings.appDetailsIntent())
        } else {
            requestPermission(permission)
        }
    }

    private fun requestPermission(permission: String) {
        requestedPermissions.edit().putBoolean(permission, true).apply()
        busy.value = true
        try {
            permissionRequest.launch(permission)
        } catch (_: ActivityNotFoundException) {
            busy.value = false
            message.value = getString(R.string.setup_settings_unavailable)
        } catch (_: SecurityException) {
            busy.value = false
            message.value = getString(R.string.setup_settings_unavailable)
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            settingsRequest.launch(intent)
        } catch (_: ActivityNotFoundException) {
            openFallbackSettings()
        } catch (_: SecurityException) {
            openFallbackSettings()
        }
    }

    private fun openFallbackSettings() {
        try {
            settingsRequest.launch(settings.appDetailsIntent())
        } catch (_: ActivityNotFoundException) {
            message.value = getString(R.string.setup_settings_unavailable)
        } catch (_: SecurityException) {
            message.value = getString(R.string.setup_settings_unavailable)
        }
    }
}
