package ai.lifemanager.escalator.updates

import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatePolicyTest {
    private val sha = "a".repeat(64)

    @Test
    fun detectsUpdatesByVersionCodeRevisionAndDirtyFlag() {
        val unavailable = AppUpdateInfoResponse(available = false)
        assertFalse(AppUpdatePolicy.isUpdateAvailable(1, "abc1234", false, unavailable))

        val newerVersion = AppUpdateInfoResponse(available = true, versionCode = 2, revision = "abc1234", sha256 = sha)
        assertTrue(AppUpdatePolicy.isUpdateAvailable(1, "abc1234", false, newerVersion))

        val olderVersion = AppUpdateInfoResponse(available = true, versionCode = 1, revision = "def5678", sha256 = sha)
        assertFalse(AppUpdatePolicy.isUpdateAvailable(2, "abc1234", false, olderVersion))

        val sameCodeDifferentRev = AppUpdateInfoResponse(available = true, versionCode = 2, revision = "def5678", sha256 = sha)
        assertTrue(AppUpdatePolicy.isUpdateAvailable(2, "abc1234", false, sameCodeDifferentRev))

        val sameCodeSameRevClean = AppUpdateInfoResponse(available = true, versionCode = 2, revision = "abc1234", sha256 = sha)
        assertFalse(AppUpdatePolicy.isUpdateAvailable(2, "abc1234", false, sameCodeSameRevClean))
        assertTrue(AppUpdatePolicy.isUpdateAvailable(2, "abc1234", true, sameCodeSameRevClean))

        val missingSha = AppUpdateInfoResponse(available = true, versionCode = 9, revision = "def5678", sha256 = "")
        assertFalse(AppUpdatePolicy.isUpdateAvailable(2, "abc1234", false, missingSha))
    }

    @Test
    fun formatsSizeInMegabytes() {
        assertEquals("", AppUpdatePolicy.formatSizeMb(null))
        assertEquals("", AppUpdatePolicy.formatSizeMb(0L))
        assertEquals("38.0 МБ", AppUpdatePolicy.formatSizeMb(38L * 1024L * 1024L))
    }
}
