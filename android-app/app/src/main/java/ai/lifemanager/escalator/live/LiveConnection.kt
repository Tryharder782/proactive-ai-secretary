package ai.lifemanager.escalator.live

interface LiveConnection : AutoCloseable {
    fun start()
    fun finishUserTurn() {}
    fun sendDeviceReceipt(receipt: DeviceEffectReceipt) {}
}
