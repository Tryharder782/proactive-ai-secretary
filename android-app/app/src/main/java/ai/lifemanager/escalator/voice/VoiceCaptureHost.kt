package ai.lifemanager.escalator.voice

/** Capability owned by the system-bound session service, only while its voice window is requested. */
interface VoiceCaptureHost {
    fun acquireCapture(owner: Any)
    fun releaseCapture(owner: Any)
}
