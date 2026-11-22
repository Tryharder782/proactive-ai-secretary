package ai.lifemanager.escalator.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognitionService

object VoiceDictationResolver {
    data class Candidate(
        val packageName: String,
        val className: String,
        val enabled: Boolean = true
    )

    private val preferredPackages = listOf(
        "com.google.android.tts",
        "com.google.android.as",
        "com.google.android.googlequicksearchbox"
    )

    fun selectComponent(candidates: List<Candidate>, ownPackage: String): Candidate? {
        val valid = candidates.filter {
            it.enabled && it.packageName.isNotBlank() && it.className.isNotBlank() && it.packageName != ownPackage
        }
        if (valid.isEmpty()) return null
        for (pkg in preferredPackages) {
            valid.firstOrNull { it.packageName == pkg }?.let { return it }
        }
        return valid.first()
    }

    fun resolveComponentName(context: Context): ComponentName? {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        val candidates = services.mapNotNull { info ->
            val serviceInfo = info.serviceInfo ?: return@mapNotNull null
            Candidate(
                packageName = serviceInfo.packageName,
                className = serviceInfo.name,
                enabled = serviceInfo.enabled
            )
        }
        return selectComponent(candidates, context.packageName)?.let {
            ComponentName(it.packageName, it.className)
        }
    }
}
