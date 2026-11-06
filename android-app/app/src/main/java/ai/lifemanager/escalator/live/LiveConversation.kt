package ai.lifemanager.escalator.live

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** Shares confirmed tool handling between the lock activity and the assistant overlay. */
class LiveConversation(
    private val context: Context,
    private val lockedTaskId: String?,
    private val kickScript: String,
    private val recordingAllowed: () -> Boolean,
    private val onTranscript: (String) -> Unit,
    private val onState: (LiveConnectionState) -> Unit,
    private val onAction: (LiveToolAction) -> Unit,
    private val createConnection: (LiveCallbacks) -> LiveConnection = { LiveClientProvider.create(context, it, recordingAllowed) }
) : LiveConnection {
    private var connection: LiveConnection? = null
    private val owner = AtomicLong()

    override fun start() {
        close()
        val token = owner.incrementAndGet()
        var handler: LiveToolHandler? = null
        connection = createConnection(LiveCallbacks(
            onState = { state ->
                if (owner.get() == token) {
                    if (state.phase in setOf(LiveConnectionState.Phase.CONNECTING, LiveConnectionState.Phase.RECONNECTING)) {
                        handler = LiveToolHandler.create(context, lockedTaskId, kickScript)
                    }
                    withContext(Dispatchers.Main.immediate) { if (owner.get() == token) onState(state) }
                }
            },
            onEvent = { event ->
                if (owner.get() == token) {
                    val action = when (event) {
                        is LiveEvent.ToolResult -> handler?.handle(event)
                            ?: LiveToolAction.Rejected("Подтверждение получено до готовности соединения. Подключитесь снова.")
                        is LiveEvent.ToolCancelled -> LiveToolAction.Rejected("Запрошена отмена команды. Уже выполненные действия не отменяются; ожидаю результат сервера.")
                        else -> null
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (owner.get() == token) {
                            if (event is LiveEvent.Transcript && event.text.isNotBlank()) onTranscript(
                                if (event.source == "user") "Вы: ${event.text}" else event.text)
                            action?.let(onAction)
                        }
                    }
                }
            }
        )).also { it.start() }
    }

    override fun close() {
        owner.incrementAndGet()
        connection?.close()
        connection = null
    }
}
