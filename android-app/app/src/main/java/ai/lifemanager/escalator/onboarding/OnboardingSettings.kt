package ai.lifemanager.escalator.onboarding

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

class OnboardingSettings(private val context: Context) {
    fun read(): List<SetupItem> = buildList {
        add(SetupItem(SetupCapability.MICROPHONE, status(granted(Manifest.permission.RECORD_AUDIO))))
        add(SetupItem(SetupCapability.NOTIFICATIONS, status(
            granted(Manifest.permission.POST_NOTIFICATIONS) &&
                context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        )))
        if (Build.VERSION.SDK_INT >= 37 && declares(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
            add(SetupItem(SetupCapability.LOCAL_NETWORK, status(granted(Manifest.permission.ACCESS_LOCAL_NETWORK))))
        }
        add(SetupItem(SetupCapability.EXACT_ALARMS, status(
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms()
        )))
        add(SetupItem(SetupCapability.FULL_SCREEN, status(
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent()
        )))
        add(SetupItem(SetupCapability.OVERLAY, status(Settings.canDrawOverlays(context))))
        val roles = context.getSystemService(RoleManager::class.java)
        add(SetupItem(SetupCapability.ASSISTANT, status(
            if (roles?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true) roles.isRoleHeld(RoleManager.ROLE_ASSISTANT) else null
        )))
        add(SetupItem(SetupCapability.BATTERY, status(
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
        )))
    }

    fun runtimePermission(capability: SetupCapability): String? = when (capability) {
        SetupCapability.MICROPHONE -> Manifest.permission.RECORD_AUDIO
        SetupCapability.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
        SetupCapability.LOCAL_NETWORK -> if (Build.VERSION.SDK_INT >= 37 && declares(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
            Manifest.permission.ACCESS_LOCAL_NETWORK
        } else null
        else -> null
    }

    fun settingsIntent(capability: SetupCapability): Intent = when (capability) {
        SetupCapability.MICROPHONE, SetupCapability.LOCAL_NETWORK -> appDetailsIntent()
        SetupCapability.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        SetupCapability.EXACT_ALARMS -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri())
        SetupCapability.FULL_SCREEN -> Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri())
        SetupCapability.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri())
        // Use the system picker; our API 37 image rejects a generic assistant-role request.
        SetupCapability.ASSISTANT -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
        // This system list lets the owner choose an exemption without requesting a new privileged permission.
        SetupCapability.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }

    fun appDetailsIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())

    fun isCoreSetupComplete(items: List<SetupItem> = read()): Boolean {
        val byCapability = items.associateBy { it.capability }
        return listOf(
            SetupCapability.MICROPHONE,
            SetupCapability.NOTIFICATIONS,
            SetupCapability.EXACT_ALARMS
        ).all { capability -> byCapability[capability]?.status == SetupItem.Status.GRANTED }
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun declares(permission: String): Boolean = context.packageManager.getPackageInfo(
        context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
    ).requestedPermissions?.contains(permission) == true

    private fun packageUri(): Uri = Uri.fromParts("package", context.packageName, null)

    private fun status(granted: Boolean?): SetupItem.Status = when (granted) {
        true -> SetupItem.Status.GRANTED
        false -> SetupItem.Status.NEEDS_ACTION
        null -> SetupItem.Status.UNAVAILABLE
    }
}
