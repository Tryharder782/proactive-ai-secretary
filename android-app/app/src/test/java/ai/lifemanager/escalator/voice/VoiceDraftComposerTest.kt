package ai.lifemanager.escalator.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDraftComposerTest {

    @Test
    fun mergeSpeechHandlesEmptyWhitespaceAndPunctuationCleanly() {
        assertEquals("поставь будильник", VoiceDraftComposer.mergeSpeech("", "поставь будильник"))
        assertEquals("поставь будильник", VoiceDraftComposer.mergeSpeech("   ", "  поставь будильник  "))
        assertEquals("купить: молоко", VoiceDraftComposer.mergeSpeech("купить: ", "молоко"))
        assertEquals("список:\nхлеб", VoiceDraftComposer.mergeSpeech("список:\n", "хлеб"))
        assertEquals("напомни завтра", VoiceDraftComposer.mergeSpeech("напомни", "завтра"))
        assertEquals("черновик", VoiceDraftComposer.mergeSpeech("черновик", "   "))
    }

    @Test
    fun uninterruptedVoiceFromEmptyDraftAutoSubmitsCleanly() {
        var s = VoiceDraftComposer.State()
        s = VoiceDraftComposer.onDictationStartRequested(s)
        assertFalse(s.manualConfirmationRequired)

        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.LISTENING, partialText = "какая погода"))
        assertEquals("какая погода", s.text)

        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.IDLE))
        val reduction = VoiceDraftComposer.onFinalResult(s, "какая погода в Токио")
        assertEquals("какая погода в Токио", reduction.autoSubmitText)
        assertEquals("", reduction.state.text)
        assertFalse(reduction.state.manualConfirmationRequired)
        assertEquals(DictationState.Phase.IDLE, reduction.state.dictation.phase)
    }

    @Test
    fun pauseButtonHoldsUtteranceInPausedDraftWithoutDuplicatingOrAutoSubmitting() {
        var s = VoiceDraftComposer.onDictationStartRequested(VoiceDraftComposer.State())
        s = VoiceDraftComposer.onDictationState(
            s,
            DictationState(DictationState.Phase.LISTENING, partialText = "напомни позвонить маме")
        )
        s = VoiceDraftComposer.onPauseRequested(s, immediateForTyping = false)
        assertTrue(s.manualConfirmationRequired)
        assertTrue(s.pausePending)

        // AndroidVoiceDictationClient emits IDLE right before onFinalResult.
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.IDLE))
        assertTrue(s.isPaused)

        val reduction = VoiceDraftComposer.onFinalResult(s, "напомни позвонить маме")
        assertNull(reduction.autoSubmitText)
        assertEquals("напомни позвонить маме", reduction.state.text)
        assertEquals("напомни позвонить маме", reduction.state.voicePrefix)
        assertTrue(reduction.state.isPaused)
        assertTrue(reduction.state.manualConfirmationRequired)
    }

    @Test
    fun pauseThenTypeThenResumeVoiceAppendsAndRequiresConfirmation() {
        var s = VoiceDraftComposer.onDictationStartRequested(VoiceDraftComposer.State())
        s = VoiceDraftComposer.onPauseRequested(s, immediateForTyping = false)
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.IDLE))
        s = VoiceDraftComposer.onFinalResult(s, "добавь задачу").state

        // User edits text while paused.
        s = VoiceDraftComposer.onUserTextChanged(s, "добавь задачу купить билеты")
        assertEquals("добавь задачу купить билеты", s.text)
        assertTrue(s.manualConfirmationRequired)
        assertEquals(DictationState.Phase.IDLE, s.dictation.phase)

        // User resumes voice to append more.
        s = VoiceDraftComposer.onDictationStartRequested(s)
        assertTrue(s.manualConfirmationRequired)
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.LISTENING, partialText = "завтра в десять"))
        assertEquals("добавь задачу купить билеты завтра в десять", s.text)

        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.IDLE))
        val reduction = VoiceDraftComposer.onFinalResult(s, "завтра в 10 утра")
        assertNull(reduction.autoSubmitText)
        assertEquals("добавь задачу купить билеты завтра в 10 утра", reduction.state.text)
        assertTrue(reduction.state.isPaused)
        assertTrue(reduction.state.manualConfirmationRequired)
    }

    @Test
    fun startTypingThenContinueByVoiceAppendsToTypedPrefixWithoutAutoSubmit() {
        var s = VoiceDraftComposer.onUserTextChanged(VoiceDraftComposer.State(), "Перенеси пару на")
        assertTrue(s.manualConfirmationRequired)

        s = VoiceDraftComposer.onDictationStartRequested(s)
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.LISTENING, partialText = "четверг"))
        assertEquals("Перенеси пару на четверг", s.text)

        val reduction = VoiceDraftComposer.onFinalResult(s, "четверг в три часа")
        assertNull(reduction.autoSubmitText)
        assertEquals("Перенеси пару на четверг в три часа", reduction.state.text)
        assertTrue(reduction.state.isPaused)
        assertTrue(reduction.state.manualConfirmationRequired)
    }

    @Test
    fun focusingTextFieldWhileListeningPausesImmediatelyAndPreservesPartialDraft() {
        var s = VoiceDraftComposer.onDictationStartRequested(VoiceDraftComposer.State())
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.LISTENING, partialText = "запиши идею"))

        s = VoiceDraftComposer.onPauseRequested(s, immediateForTyping = true)
        assertTrue(s.isPaused)
        assertTrue(s.manualConfirmationRequired)
        assertFalse(s.pausePending)
        assertEquals("запиши идею", s.text)
        assertEquals("запиши идею", s.voicePrefix)
        assertEquals(VoiceDraftComposer.PAUSED_WITH_DRAFT_MESSAGE, s.dictation.message)
    }

    @Test
    fun clearingDraftResetsConfirmationRequirementAndErrorPreservesDraft() {
        var s = VoiceDraftComposer.onUserTextChanged(VoiceDraftComposer.State(), "черновик")
        s = VoiceDraftComposer.onDictationStartRequested(s)
        s = VoiceDraftComposer.onDictationState(s, DictationState(DictationState.Phase.ERROR, message = "Нет сети"))
        assertEquals("черновик", s.text)
        assertTrue(s.manualConfirmationRequired)
        assertEquals(DictationState.Phase.ERROR, s.dictation.phase)

        s = VoiceDraftComposer.onUserTextChanged(s, "")
        assertEquals("", s.text)
        assertFalse(s.manualConfirmationRequired)
        assertEquals(DictationState.Phase.IDLE, s.dictation.phase)

        s = VoiceDraftComposer.onUserTextChanged(s, "текст")
        val reset = VoiceDraftComposer.onSubmittedOrReset()
        assertEquals("", reset.text)
        assertFalse(reset.manualConfirmationRequired)
        assertEquals(DictationState.Phase.IDLE, reset.dictation.phase)
    }
}
