package ai.lifemanager.escalator.voice

object VoiceDraftComposer {
    const val PAUSED_WITH_DRAFT_MESSAGE = "На паузе · допечатайте, продолжите голосом или отправьте"
    const val PAUSED_EMPTY_MESSAGE = "Голосовой ввод на паузе — нажмите микрофон или введите текст"

    data class State(
        val text: String = "",
        val voicePrefix: String = "",
        val manualConfirmationRequired: Boolean = false,
        val pausePending: Boolean = false,
        val dictation: DictationState = DictationState()
    ) {
        val isListening: Boolean get() = dictation.isListening
        val isPaused: Boolean get() = dictation.isPaused
    }

    data class Reduction(
        val state: State,
        val autoSubmitText: String? = null
    )

    fun mergeSpeech(prefix: String, speech: String): String {
        val cleanSpeech = speech.trim()
        if (cleanSpeech.isEmpty()) return prefix
        if (prefix.isBlank()) return cleanSpeech
        return if (prefix.last().isWhitespace()) prefix + cleanSpeech else "$prefix $cleanSpeech"
    }

    fun onDictationStartRequested(state: State): State {
        val prefix = state.text
        val requiresConfirm = state.manualConfirmationRequired || prefix.isNotBlank() || state.isPaused
        return state.copy(
            voicePrefix = prefix,
            manualConfirmationRequired = requiresConfirm,
            pausePending = false,
            // Wait for VoiceDictationCallbacks.onState(LISTENING) rather than forcing LISTENING before startListening().
            dictation = DictationState(phase = DictationState.Phase.IDLE)
        )
    }

    fun onPauseRequested(state: State, immediateForTyping: Boolean): State {
        if (immediateForTyping) {
            val draft = state.text
            val message = if (draft.isNotBlank()) PAUSED_WITH_DRAFT_MESSAGE else PAUSED_EMPTY_MESSAGE
            return state.copy(
                voicePrefix = draft,
                manualConfirmationRequired = true,
                pausePending = false,
                dictation = DictationState(phase = DictationState.Phase.PAUSED, message = message)
            )
        }
        return state.copy(
            manualConfirmationRequired = true,
            pausePending = true
        )
    }

    fun onDictationState(state: State, incoming: DictationState): State {
        return when (incoming.phase) {
            DictationState.Phase.LISTENING -> {
                val merged = if (incoming.partialText.isNotBlank()) {
                    mergeSpeech(state.voicePrefix, incoming.partialText)
                } else {
                    state.text
                }
                state.copy(text = merged, dictation = incoming)
            }

            DictationState.Phase.ERROR -> {
                state.copy(
                    voicePrefix = state.text,
                    pausePending = false,
                    dictation = incoming
                )
            }

            DictationState.Phase.IDLE -> {
                // Keep voicePrefix untouched: AndroidVoiceDictationClient emits IDLE right before onFinalResult.
                when {
                    state.pausePending -> {
                        val message = if (state.text.isNotBlank()) PAUSED_WITH_DRAFT_MESSAGE else PAUSED_EMPTY_MESSAGE
                        state.copy(
                            pausePending = false,
                            manualConfirmationRequired = true,
                            dictation = DictationState(phase = DictationState.Phase.PAUSED, message = message)
                        )
                    }

                    state.manualConfirmationRequired && state.text.isNotBlank() -> {
                        state.copy(
                            dictation = DictationState(
                                phase = DictationState.Phase.PAUSED,
                                message = PAUSED_WITH_DRAFT_MESSAGE
                            )
                        )
                    }

                    else -> state.copy(dictation = incoming)
                }
            }

            DictationState.Phase.PAUSED -> state.copy(dictation = incoming)
        }
    }

    fun onFinalResult(state: State, text: String): Reduction {
        val merged = mergeSpeech(state.voicePrefix, text)
        if (state.manualConfirmationRequired || state.pausePending) {
            val holdPaused = merged.isNotBlank() || state.pausePending
            val nextDictation = DictationState(
                phase = if (holdPaused) DictationState.Phase.PAUSED else DictationState.Phase.IDLE,
                message = when {
                    merged.isNotBlank() -> PAUSED_WITH_DRAFT_MESSAGE
                    holdPaused -> PAUSED_EMPTY_MESSAGE
                    else -> null
                }
            )
            return Reduction(
                state = state.copy(
                    text = merged,
                    voicePrefix = merged,
                    manualConfirmationRequired = holdPaused,
                    pausePending = false,
                    dictation = nextDictation
                ),
                autoSubmitText = null
            )
        }

        val cleaned = merged.trim()
        return if (cleaned.isNotEmpty()) {
            Reduction(state = State(), autoSubmitText = cleaned)
        } else {
            Reduction(
                state = state.copy(
                    text = "",
                    voicePrefix = "",
                    pausePending = false,
                    dictation = DictationState(phase = DictationState.Phase.IDLE)
                ),
                autoSubmitText = null
            )
        }
    }

    fun onUserTextChanged(state: State, newText: String): State {
        if (newText.isBlank()) {
            return State(text = newText)
        }
        return state.copy(
            text = newText,
            voicePrefix = newText,
            manualConfirmationRequired = true,
            pausePending = false,
            dictation = DictationState(phase = DictationState.Phase.IDLE)
        )
    }

    fun onSubmittedOrReset(): State = State()
}
