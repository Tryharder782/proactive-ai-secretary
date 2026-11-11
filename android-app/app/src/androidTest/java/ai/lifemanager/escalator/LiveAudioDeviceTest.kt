package ai.lifemanager.escalator

import ai.lifemanager.escalator.live.AndroidPcmAudioFactory
import ai.lifemanager.escalator.live.AudioOutputEvent
import ai.lifemanager.escalator.live.ManagedLiveAudio
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Real Android endpoints, silence only; this cannot establish human-audible playback. */
@RunWith(AndroidJUnit4::class)
class LiveAudioDeviceTest {
    @Test
    fun nativeCaptureCanPauseResumeAndReleaseWhilePlaybackHeadActuallyAdvances() = runBlocking {
        val observed = CopyOnWriteArrayList<AudioOutputEvent>()
        val failures = AtomicInteger()
        val audio = ManagedLiveAudio(AndroidPcmAudioFactory(), { true })
        audio.setOutputObserver { observed.add(it) }
        try {
            audio.start({}, { failures.incrementAndGet() })
            audio.setInputEnabled(false)
            delay(100)
            audio.setInputEnabled(true)
            delay(100)
            audio.play(ByteArray(24000)) // 500ms of 24kHz silence, exceeding AudioTrack's startup threshold.
            withTimeout(10000) { while (observed.none { it.kind == AudioOutputEvent.Kind.FIRST_RENDER }) delay(20) }
            withTimeout(10000) { while (!audio.isPlaybackIdle()) delay(20) }
            assertEquals("playback_head", observed.first { it.kind == AudioOutputEvent.Kind.FIRST_RENDER }.source)
            audio.interruptPlayback()
            audio.setInputEnabled(false)
            assertEquals(0, failures.get())
        } finally {
            audio.close()
            withTimeout(3000) { audio.awaitClosed() }
        }
    }
}
