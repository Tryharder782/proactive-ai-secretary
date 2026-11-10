package ai.lifemanager.escalator.timers

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TimerPlaybackTest {
    @After fun cleanup() { TimerPlayback.closeAll() }

    @Test fun twoTimersShareOneToneAndOnlyTheLastStopClosesIt() {
        val sound = FakeSound()
        TimerPlayback.begin("first") { sound }
        TimerPlayback.begin("first") { error("Duplicate factory call") }
        TimerPlayback.begin("second") { error("Second concurrent tone") }
        assertEquals(1, sound.starts)
        TimerPlayback.stop("stale-generation")
        TimerPlayback.stop("first")
        assertEquals(0, sound.closes)
        assertEquals(TimerSignalStatus.PLAYING, TimerPlayback.status.value)
        TimerPlayback.stop("second")
        assertEquals(1, sound.closes)
        assertEquals(TimerSignalStatus.STOPPED, TimerPlayback.status.value)
    }

    @Test fun failedStartCanRetryAndFailedStopIsNeverReportedAsStopped() {
        val sound = FakeSound().apply { available = false }
        TimerPlayback.begin("first") { sound }
        assertEquals(TimerSignalStatus.UNAVAILABLE, TimerPlayback.status.value)
        val recovered = FakeSound()
        TimerPlayback.begin("first") { recovered }
        assertEquals(1, sound.closes)
        assertEquals(TimerSignalStatus.PLAYING, TimerPlayback.status.value)
        recovered.failClose = true
        try { TimerPlayback.stop("first"); fail("Stop failure ignored") } catch (_: IllegalStateException) { }
        assertEquals(TimerSignalStatus.UNAVAILABLE, TimerPlayback.status.value)
        TimerPlayback.stop("first")
        assertEquals(2, recovered.closes)
        assertEquals(TimerSignalStatus.STOPPED, TimerPlayback.status.value)
    }

    private class FakeSound : TimerSound {
        var starts = 0
        var closes = 0
        var available = true
        var failClose = false
        override fun start(): Boolean { starts++; return available }
        override fun close() { closes++; if (failClose) { failClose = false; error("Stop failed") } }
    }
}
