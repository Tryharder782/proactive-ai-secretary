package ai.lifemanager.escalator.live

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

/** Shares confirmed tool handling between the lock activity and the assistant overlay. */
class LiveConversation(
    private val context: Context,
    private val lockedTaskId: String?,
    private val kickScript: String,
    private val recordingAllowed: () -> Boolean,
    private val onTranscript: (String) -> Unit,
    private val onState: (LiveConnectionState) -> Unit,
    private val onAction: (LiveToolAction) -> Unit,
    private val createConnection: (LiveCallbacks) -> LiveConnection = { LiveClientProvider.create(context, it, recordingAllowed) },
    lockedGeneration: String? = null
) : LiveConnection {
    private val connection = AtomicReference<LiveConnection?>()
    private val lifetime = LiveLifetime()
    private val callbacksMutex = Mutex()
    private var started = false
    private var expectedLockedGeneration: String? = lockedGeneration

    override fun start() {
        if (lifetime.ifActive { if (started) false else { started = true; true } } != true) return
        var handler: LiveToolHandler? = null
        val created = createConnection(LiveCallbacks(
            onState = { state ->
                owned { callbacksMutex.withLock {
                    if (state.phase in setOf(LiveConnectionState.Phase.CONNECTING, LiveConnectionState.Phase.RECONNECTING)) {
                        handler = LiveToolHandler.create(
                            context,
                            lockedTaskId,
                            kickScript,
                            expectedLockedGeneration,
                            lifetime::checkActive
                        )
                    }
                    withContext(Dispatchers.Main.immediate) { lifetime.ifActive { onState(state) } }
                } }
            },
            onEvent = { event ->
                owned { callbacksMutex.withLock {
                    val action = when (event) {
                        is LiveEvent.ToolResult -> handler?.handle(event)
                            ?: LiveToolAction.Rejected("Подтверждение получено до готовности соединения. Подключитесь снова.")
                        is LiveEvent.ToolCancelled -> LiveToolAction.Rejected("Запрошена отмена команды. Уже выполненные действия не отменяются; ожидаю результат сервера.")
                        else -> null
                    }
                    if (action is LiveToolAction.AlarmSynced && action.generation != null) {
                        expectedLockedGeneration = action.generation
                    }
                    withContext(Dispatchers.Main.immediate) {
                        lifetime.ifActive {
                            if (event is LiveEvent.Transcript && event.text.isNotBlank()) onTranscript(
                                if (event.source == "user") "Вы: ${event.text}" else event.text)
                            action?.let(onAction)
                        }
                    }
                } }
            }
        ))
        val installed = lifetime.ifActive { connection.set(created); created.start(); true } == true
        if (!installed) created.close()
    }

    override fun close() {
        lifetime.close()
        connection.getAndSet(null)?.close()
    }

    private suspend fun owned(block: suspend () -> Unit) {
        try { lifetime.run(block) } catch (error: CancellationException) { if (lifetime.isActive()) throw error }
    }
}
