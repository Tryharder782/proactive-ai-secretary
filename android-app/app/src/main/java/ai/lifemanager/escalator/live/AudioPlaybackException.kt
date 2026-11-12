package ai.lifemanager.escalator.live

/** A fixed diagnostic code; never includes audio, transcripts or native exception text. */
internal class AudioPlaybackException(val reason: String) : IllegalStateException(reason)
