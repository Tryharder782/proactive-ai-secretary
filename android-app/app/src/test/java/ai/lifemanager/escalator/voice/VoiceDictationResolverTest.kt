package ai.lifemanager.escalator.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceDictationResolverTest {
    private val ownPkg = "ai.lifemanager.escalator"

    @Test
    fun excludesOwnStubRecognitionServiceAndDisabledEntries() {
        val candidates = listOf(
            VoiceDictationResolver.Candidate(ownPkg, "$ownPkg.voice.ProactiveRecognitionService", enabled = true),
            VoiceDictationResolver.Candidate("com.google.android.tts", "GoogleTTS", enabled = false)
        )
        assertNull(VoiceDictationResolver.selectComponent(candidates, ownPkg))
    }

    @Test
    fun prioritizesGoogleTtsOverAiAiQuickSearchAndOtherExternalServices() {
        val thirdParty = VoiceDictationResolver.Candidate("com.other.stt", "OtherStt")
        val quickSearch = VoiceDictationResolver.Candidate("com.google.android.googlequicksearchbox", "GoogleStt")
        val aiai = VoiceDictationResolver.Candidate("com.google.android.as", "AiAiStt")
        val googleTts = VoiceDictationResolver.Candidate("com.google.android.tts", "GoogleTTSRecognitionService")
        val self = VoiceDictationResolver.Candidate(ownPkg, "ProactiveRecognitionService")

        assertEquals(googleTts, VoiceDictationResolver.selectComponent(listOf(self, thirdParty, aiai, quickSearch, googleTts), ownPkg))
        assertEquals(aiai, VoiceDictationResolver.selectComponent(listOf(self, thirdParty, quickSearch, aiai), ownPkg))
        assertEquals(quickSearch, VoiceDictationResolver.selectComponent(listOf(self, thirdParty, quickSearch), ownPkg))
        assertEquals(thirdParty, VoiceDictationResolver.selectComponent(listOf(self, thirdParty), ownPkg))
    }
}
