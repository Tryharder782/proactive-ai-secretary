package ai.lifemanager.escalator.voice

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationBeepSuppressorTest {
    private class FakeAudioAdapter(
        initiallyMuted: Set<Int> = emptySet(),
        private val failOnMute: Set<Int> = emptySet()
    ) : DictationBeepSuppressor.StreamMuteAdapter {
        val mutedStreams = initiallyMuted.toMutableSet()
        val muteCalls = mutableListOf<Int>()
        val unmuteCalls = mutableListOf<Int>()

        override fun isMuted(stream: Int): Boolean = stream in mutedStreams

        override fun mute(stream: Int) {
            if (stream in failOnMute) throw SecurityException("DND restriction for stream $stream")
            muteCalls.add(stream)
            mutedStreams.add(stream)
        }

        override fun unmute(stream: Int) {
            unmuteCalls.add(stream)
            mutedStreams.remove(stream)
        }
    }

    private class FakeScheduler : DictationBeepSuppressor.DelayedScheduler {
        data class Entry(val runAtMs: Long, val action: () -> Unit, var cancelled: Boolean = false)

        var nowMs: Long = 0L
        private val entries = mutableListOf<Entry>()

        override fun postDelayed(delayMs: Long, action: () -> Unit): Any =
            Entry(nowMs + delayMs, action).also { entries.add(it) }

        override fun cancel(token: Any) {
            (token as? Entry)?.cancelled = true
        }

        fun advanceBy(ms: Long) {
            nowMs += ms
            while (true) {
                val due = entries
                    .filter { !it.cancelled && it.runAtMs <= nowMs }
                    .minByOrNull { it.runAtMs } ?: break
                due.cancelled = true
                due.action()
            }
        }
    }

    private val testStreams = listOf(
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_SYSTEM,
        AudioManager.STREAM_NOTIFICATION
    )

    @Test
    fun mutesOnlyPreviouslyUnmutedStreamsAndRestoresAfterDelay() {
        val adapter = FakeAudioAdapter(initiallyMuted = setOf(AudioManager.STREAM_NOTIFICATION))
        val scheduler = FakeScheduler()
        val controller = DictationBeepSuppressor.Controller(adapter, scheduler, testStreams, restoreDelayMs = 450L)

        controller.suppress()
        assertEquals(listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM), adapter.muteCalls)
        assertTrue(AudioManager.STREAM_NOTIFICATION in adapter.mutedStreams)

        controller.scheduleRestore()
        scheduler.advanceBy(449L)
        assertTrue(AudioManager.STREAM_MUSIC in adapter.mutedStreams)
        assertTrue(AudioManager.STREAM_SYSTEM in adapter.mutedStreams)

        scheduler.advanceBy(1L)
        assertFalse(AudioManager.STREAM_MUSIC in adapter.mutedStreams)
        assertFalse(AudioManager.STREAM_SYSTEM in adapter.mutedStreams)
        // Previously muted stream stays untouched.
        assertTrue(AudioManager.STREAM_NOTIFICATION in adapter.mutedStreams)
        assertEquals(listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM), adapter.unmuteCalls)
    }

    @Test
    fun secondSuppressCancelsPendingRestoreWithoutDoubleMuting() {
        val adapter = FakeAudioAdapter()
        val scheduler = FakeScheduler()
        val controller = DictationBeepSuppressor.Controller(adapter, scheduler, testStreams, restoreDelayMs = 450L)

        controller.suppress()
        controller.scheduleRestore()
        scheduler.advanceBy(200L)

        // New dictation starts before 450ms restore fires.
        controller.suppress()
        assertEquals(testStreams, adapter.muteCalls)
        scheduler.advanceBy(450L)
        assertEquals(emptyList<Int>(), adapter.unmuteCalls)
        assertEquals(testStreams.toSet(), adapter.mutedStreams)

        controller.restoreImmediately()
        assertEquals(emptySet<Int>(), adapter.mutedStreams)
        assertEquals(testStreams, adapter.unmuteCalls)
    }

    @Test
    fun safetyTimeoutUnmutesLeakedSessionAndDndStreamFailureIsIsolated() {
        val adapter = FakeAudioAdapter(failOnMute = setOf(AudioManager.STREAM_NOTIFICATION))
        val scheduler = FakeScheduler()
        val controller = DictationBeepSuppressor.Controller(
            adapter,
            scheduler,
            testStreams,
            restoreDelayMs = 450L,
            safetyTimeoutMs = 30_000L
        )

        controller.suppress()
        assertEquals(setOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM), adapter.mutedStreams)
        assertEquals(emptyList<Int>(), adapter.unmuteCalls)

        // Even if scheduleRestore is never called, safety timeout unmutes cleanly.
        scheduler.advanceBy(30_000L)
        assertEquals(emptySet<Int>(), adapter.mutedStreams)
        assertEquals(listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM), adapter.unmuteCalls)
    }
}
