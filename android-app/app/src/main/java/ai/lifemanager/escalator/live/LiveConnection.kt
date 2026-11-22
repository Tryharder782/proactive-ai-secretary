package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.assist.AttachedImagePayload

interface LiveConnection : AutoCloseable {
    fun start()
    fun finishUserTurn() {}
    fun resumeUserTurn() {}
    fun setMicrophoneEnabled(enabled: Boolean) {}
    fun setAttachedImage(image: AttachedImagePayload?) {}
    fun sendDeviceReceipt(receipt: DeviceEffectReceipt) {}
}
