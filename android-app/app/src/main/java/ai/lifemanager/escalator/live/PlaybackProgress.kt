package ai.lifemanager.escalator.live

/** Android output counters; rendered frames are not a claim that a person heard sound. */
data class PlaybackProgress(val renderedFrames: Long, val pendingFrames: Long)
