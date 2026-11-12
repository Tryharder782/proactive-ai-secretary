@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.content.pm.ServiceInfo
import android.app.Service

class ProactiveVoiceSessionService : VoiceInteractionSessionService(), VoiceCaptureHost {
    private val capture = VoiceCaptureOwners(
        { startForeground(VoiceCaptureNotification.ID, VoiceCaptureNotification.build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) },
        { stopForeground(Service.STOP_FOREGROUND_REMOVE) }
    )
    override fun acquireCapture(owner: Any) = capture.acquire(owner)
    override fun releaseCapture(owner: Any) = capture.release(owner)
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return ProactivePowerButtonSession(this)
    }
    override fun onDestroy() { try { capture.close() } finally { super.onDestroy() } }
}
