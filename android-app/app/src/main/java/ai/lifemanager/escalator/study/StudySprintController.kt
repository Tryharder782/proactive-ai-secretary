package ai.lifemanager.escalator.study

import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.dto.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread confined. One outstanding mutation sends only the latest server ID, never a chat history. */
class StudySprintController(
    private val sendTurn: suspend (SubagentTurnRequest) -> BackendResult<SubagentTurnResponse>,
    private val elapsedMs: () -> Long,
    private val epochMs: () -> Long,
    private val bootCount: () -> Int,
    restored: StudySprintState = StudySprintState(),
    private val recoverSession: suspend (String?) -> BackendResult<StudyRecoveryResponse> = {
        BackendResult.Failure(BackendResult.Kind.HTTP, "Недоступно", 409)
    }
) {
    private val restoredInterrupted = restored.busy
    val restoredFromSavedState = restored.session != null || restored.busy
    private val mutableState = MutableStateFlow(if (restored.busy) restored.copy(busy = false, finishing = false,
        error = "Приложение перезапущено во время запроса. Его результат неизвестен; автоматической повторной отправки нет.") else restored)
    private var epoch = 0
    val state = mutableState.asStateFlow()

    fun reset(newState: StudySprintState = StudySprintState()) {
        epoch += 1
        mutableState.value = newState
    }

    fun edit(text: String) {
        val current = mutableState.value
        if (!current.busy && current.report == null) mutableState.value = current.copy(draft = text, error = null)
    }

    fun showError(message: String) { mutableState.value = mutableState.value.copy(error = message) }

    fun acceptSession(session: ActiveSubagentSession, warning: String? = null) {
        if (mutableState.value.session != null) return
        val durationMs = session.timeLimitMin.toLong() * 60_000
        mutableState.value = StudySprintState(session = session, deadlineElapsedMs = elapsedMs() + durationMs,
            deadlineEpochMs = epochMs() + durationMs, bootCount = bootCount(), notice = warning)
    }

    suspend fun recover(taskId: String? = null, silentIfAbsent: Boolean = false): Boolean {
        val initial = state.value
        if (initial.busy) return false
        val targetTaskId = taskId?.trim()?.takeIf { it.isNotEmpty() } ?: initial.session?.taskId
        val activeEpoch = epoch
        if (!silentIfAbsent) {
            mutableState.value = initial.copy(busy = true, finishing = false, error = null)
        }
        try {
            return when (val result = recoverSession(targetTaskId)) {
                is BackendResult.Failure -> {
                    if (epoch == activeEpoch && !silentIfAbsent) {
                        showError(result.message)
                    }
                    false
                }
                is BackendResult.Success -> {
                    if (epoch != activeEpoch) {
                        false
                    } else if (targetTaskId != null && result.value.taskId != targetTaskId) {
                        if (!silentIfAbsent) {
                            showError("Сервер подтвердил другую задачу. Блокировка остаётся.")
                        }
                        false
                    } else {
                        applyRecovery(result.value, initial)
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (epoch == activeEpoch && !silentIfAbsent) {
                showError("Не удалось восстановить учебную сессию. Блокировка остаётся.")
            }
            return false
        } finally {
            if (epoch == activeEpoch && !silentIfAbsent) {
                mutableState.value = state.value.copy(busy = false, finishing = false)
            }
        }
    }

    suspend fun start(taskId: String, request: suspend () -> BackendResult<ActiveSubagentSession>) {
        if (state.value.busy || state.value.session != null) return
        val activeEpoch = epoch
        mutableState.value = state.value.copy(busy = true, error = null)
        try {
            when (val result = request()) {
                is BackendResult.Failure -> if (epoch == activeEpoch) {
                    if (!tryRecoverOnStartFailure(taskId)) {
                        mutableState.value = state.value.copy(error = result.message)
                    }
                }
                is BackendResult.Success -> if (epoch == activeEpoch) {
                    if (result.value.taskId != taskId) showError("Сервер подтвердил другую задачу. Блокировка остаётся.")
                    else acceptSession(result.value, result.warning?.message)
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { if (epoch == activeEpoch) showError("Не удалось подтвердить запуск спринта. Попробуйте ещё раз.") }
        finally { if (epoch == activeEpoch) mutableState.value = state.value.copy(busy = false) }
    }

    suspend fun submit(finish: Boolean) {
        val initial = state.value
        val session = initial.session ?: return
        if (initial.busy || initial.report != null) return
        if (!finish && initial.draft.isBlank()) { showError("Введите или продиктуйте ответ."); return }
        if (finish && initial.draft.isNotBlank()) { showError("Сначала отправьте ответ или очистите поле."); return }
        val activeEpoch = epoch
        mutableState.value = initial.copy(busy = true, finishing = finish, error = null)
        try {
            val answer = initial.draft.trim()
            when (val result = sendTurn(SubagentTurnRequest(session.taskId, session.subagentInteractionId, answer, finish))) {
                is BackendResult.Failure -> if (epoch == activeEpoch) {
                    if (!tryRecoverAfterAmbiguousTurn(session, initial, finish)) {
                        showError(result.message)
                    }
                }
                is BackendResult.Success -> if (epoch == activeEpoch) {
                    val response = result.value
                    // Recheck injected results as well as the HTTP transport boundary.
                    require(response.isCompleted == finish)
                    val report = if (finish) StudyMasteryReport.parse(requireNotNull(response.finalReport)) else null
                    require(finish || response.finalReport == null)
                    mutableState.value = state.value.copy(session = session.copy(
                        subagentInteractionId = response.subagentInteractionId, openingQuestion = response.tutorReply),
                        draft = "", lastAnswer = if (finish) initial.lastAnswer else answer, report = report)
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { if (epoch == activeEpoch) showError("Сервер не подтвердил корректный результат спринта. Блокировка остаётся.") }
        finally { if (epoch == activeEpoch) mutableState.value = state.value.copy(busy = false, finishing = false) }
    }

    private suspend fun tryRecoverOnStartFailure(taskId: String): Boolean {
        val recovery = try {
            recoverSession(taskId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return false
        }
        if (recovery !is BackendResult.Success || recovery.value.taskId != taskId) return false
        return try {
            applyRecovery(recovery.value, state.value)
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun tryRecoverAfterAmbiguousTurn(
        session: ActiveSubagentSession,
        initial: StudySprintState,
        finish: Boolean
    ): Boolean {
        val recovery = try {
            recoverSession(session.taskId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return false
        }
        if (recovery !is BackendResult.Success) return false
        val value = recovery.value
        if (value.taskId != session.taskId) return false
        if (value.status == "completed" || value.isCompleted) {
            return try {
                applyRecovery(value, initial)
            } catch (_: Exception) {
                false
            }
        }
        val remoteSession = value.subagentSession ?: return false
        if (remoteSession.subagentInteractionId == session.subagentInteractionId) {
            return false
        }
        return try {
            val applied = applyRecovery(value, initial)
            if (applied && finish) {
                mutableState.value = mutableState.value.copy(
                    notice = "Сессия синхронизирована с сервером. Подтвердите завершение спринта."
                )
            }
            applied
        } catch (_: Exception) {
            false
        }
    }

    private fun applyRecovery(recovered: StudyRecoveryResponse, previous: StudySprintState): Boolean {
        if (recovered.status == "completed" || recovered.isCompleted) {
            val report = StudyMasteryReport.parse(requireNotNull(recovered.finalReport))
            val currentSession = previous.session?.takeIf { it.taskId == recovered.taskId }
                ?: ActiveSubagentSession(
                    subagentInteractionId = "completed:${recovered.taskId}",
                    taskId = recovered.taskId,
                    model = "recovered",
                    openingQuestion = report.summary,
                    timeLimitMin = 1
                )
            mutableState.value = previous.copy(
                session = currentSession,
                draft = "",
                busy = false,
                finishing = false,
                error = null,
                report = report
            )
            return true
        }
        require(recovered.status == "in_progress")
        val recoveredSession = requireNotNull(recovered.subagentSession)
        require(recoveredSession.taskId == recovered.taskId)
        val remainingSeconds = requireNotNull(recovered.remainingSeconds).coerceAtLeast(0)
        val durationMs = remainingSeconds.toLong() * 1_000L
        val deadlineEpoch = recovered.deadlineEpochMs?.takeIf { it > 0L } ?: (epochMs() + durationMs)
        val sameSessionId = previous.session?.subagentInteractionId == recoveredSession.subagentInteractionId
        val draftWasCommitted = !sameSessionId &&
            previous.draft.isNotBlank() &&
            previous.draft.trim() == recovered.lastAnswer.trim()
        val preservedDraft = if (draftWasCommitted) "" else previous.draft
        val effectiveLastAnswer = recovered.lastAnswer.ifBlank {
            if (sameSessionId) previous.lastAnswer else ""
        }
        val notice = when {
            !sameSessionId && preservedDraft.isNotBlank() ->
                "Сессия синхронизирована с сервером. Проверьте черновик и отправьте ответ."
            restoredInterrupted && sameSessionId ->
                "Запрос до перезапуска не был зафиксирован сервером. Вы можете отправить ответ снова."
            else -> previous.notice
        }
        mutableState.value = StudySprintState(
            session = recoveredSession,
            draft = preservedDraft,
            lastAnswer = effectiveLastAnswer,
            deadlineElapsedMs = elapsedMs() + durationMs,
            deadlineEpochMs = deadlineEpoch,
            bootCount = bootCount(),
            busy = false,
            finishing = false,
            error = null,
            notice = notice,
            report = null
        )
        return true
    }
}
