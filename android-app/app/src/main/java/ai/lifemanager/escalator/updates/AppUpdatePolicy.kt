package ai.lifemanager.escalator.updates

import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import java.util.Locale

object AppUpdatePolicy {
    fun isUpdateAvailable(
        localVersionCode: Int,
        localRevision: String,
        localDirty: Boolean,
        remote: AppUpdateInfoResponse
    ): Boolean {
        if (!remote.available) return false
        val remoteCode = remote.versionCode ?: return false
        val remoteSha = remote.sha256?.trim().orEmpty()
        if (remoteSha.length != 64) return false
        if (remoteCode > localVersionCode) return true
        if (remoteCode < localVersionCode) return false
        val remoteRev = remote.revision?.trim().orEmpty()
        if (remoteRev.isEmpty()) return false
        if (localRevision.trim() != remoteRev) return true
        return localDirty
    }

    fun formatSizeMb(sizeBytes: Long?): String {
        val bytes = sizeBytes ?: return ""
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f МБ", mb)
    }
}
