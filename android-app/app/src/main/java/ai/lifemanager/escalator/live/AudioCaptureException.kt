package ai.lifemanager.escalator.live

/** Fixed capture-policy diagnostic without speech or platform exception text. */
internal class AudioCaptureException(val reason: String) : IllegalStateException(reason)
