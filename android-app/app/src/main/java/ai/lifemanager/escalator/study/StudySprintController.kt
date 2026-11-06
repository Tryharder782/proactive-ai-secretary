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
    restored: StudySprintState = StudySprintState()
) {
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

    suspend fun start(taskId: String, request: suspend () -> BackendResult<ActiveSubagentSession>) {
        if (state.value.busy || state.value.session != null) return
        val activeEpoch = epoch
        mutableState.value = state.value.copy(busy = true, error = null)
        try {
            when (val result = request()) {
                is BackendResult.Failure -> if (epoch == activeEpoch) {
                    mutableState.value = state.value.copy(error = result.message)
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
                is BackendResult.Failure -> if (epoch == activeEpoch) showError(result.message)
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
}
