package ai.lifemanager.escalator.live

interface LiveConnection : AutoCloseable {
    fun start()
    fun finishUserTurn() {}
    fun resumeUserTurn() {}
    fun sendDeviceReceipt(receipt: DeviceEffectReceipt) {}
}
