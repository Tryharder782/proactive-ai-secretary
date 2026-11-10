package ai.lifemanager.escalator.timers

interface TimerSound : AutoCloseable {
    fun start(): Boolean
}
