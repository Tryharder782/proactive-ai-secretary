package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.assist.AttachedImagePayload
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
    private val createConnection: (LiveCallbacks) -> LiveConnection = { LiveClientProvider.create(context, it, recordingAllowed, lockedTaskId) },
    lockedGeneration: String? = null
) : LiveConnection {
    private val connection = AtomicReference<LiveConnection?>()
    private val lifetime = LiveLifetime()
    private val callbacksMutex = Mutex()
    private var started = false
    private var expectedLockedGeneration: String? = lockedGeneration
    @Volatile private var pendingAttachedImage: AttachedImagePayload? = null
    private var transcriptSource: String? = null
    private var transcriptResetOnNext: Boolean = false
    private val transcriptBuffer = StringBuilder()

    override fun start() {
        if (lifetime.ifActive { if (started) false else { started = true; true } } != true) return
        var handler: LiveToolHandler? = null
        val created = createConnection(LiveCallbacks(
            onState = { state ->
                owned { callbacksMutex.withLock {
                    if (state.phase in setOf(LiveConnectionState.Phase.CONNECTING, LiveConnectionState.Phase.RECONNECTING)) {
                        transcriptBuffer.clear()
                        transcriptSource = null
                        transcriptResetOnNext = false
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
                        is LiveEvent.ToolCancelled -> LiveToolAction.fromCancellation(event)
                        else -> null
                    }
                    if (event is LiveEvent.ToolResult && event.callId != null && action != null) {
                        lifetime.checkActive()
                        val receipt = handler?.receiptFor(event, action) ?: DeviceEffectReceipt.from(event.callId, action)
                        lifetime.checkActive()
                        connection.get()?.sendDeviceReceipt(receipt)
                    }
                    if (action is LiveToolAction.AlarmSynced && action.generation != null) {
                        expectedLockedGeneration = action.generation
                    }
                    val renderedTranscript = if (event is LiveEvent.Transcript) {
                        if (event.interrupted) {
                            transcriptBuffer.clear()
                            transcriptSource = null
                            transcriptResetOnNext = false
                            null
                        } else if (event.text.isNotBlank()) {
                            if (transcriptSource != event.source || transcriptResetOnNext) {
                                transcriptBuffer.clear()
                                transcriptSource = event.source
                                transcriptResetOnNext = false
                            }
                            transcriptBuffer.append(event.text)
                            if (event.finished) {
                                transcriptResetOnNext = true
                            }
                            val text = transcriptBuffer.toString().trim()
                            if (text.isNotEmpty()) {
                                if (event.source == "user") "Вы: $text" else text
                            } else null
                        } else {
                            if (event.finished) transcriptResetOnNext = true
                            null
                        }
                    } else null
                    withContext(Dispatchers.Main.immediate) {
                        lifetime.ifActive {
                            if (renderedTranscript != null) onTranscript(renderedTranscript)
                            action?.let(onAction)
                        }
                    }
                } }
            }
        ))
        val installed = lifetime.ifActive {
            connection.set(created)
            created.start()
            pendingAttachedImage?.let(created::setAttachedImage)
            true
        } == true
        if (!installed) created.close()
    }

    override fun finishUserTurn() {
        connection.get()?.finishUserTurn()
    }

    override fun resumeUserTurn() { connection.get()?.resumeUserTurn() }

    override fun setMicrophoneEnabled(enabled: Boolean) { connection.get()?.setMicrophoneEnabled(enabled) }

    override fun setAttachedImage(image: AttachedImagePayload?) {
        pendingAttachedImage = image
        connection.get()?.setAttachedImage(image)
    }

    override fun close() {
        lifetime.close()
        connection.getAndSet(null)?.close()
    }

    private suspend fun owned(block: suspend () -> Unit) {
        try { lifetime.run(block) } catch (error: CancellationException) { if (lifetime.isActive()) throw error }
    }
}
