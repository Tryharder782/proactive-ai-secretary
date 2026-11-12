package ai.lifemanager.escalator.live

import org.junit.Assert.*
import org.junit.Test

class LiveInputPacerTest {
    @Test fun waitsForTwentyMillisecondsOfPcmBeforeSendingNextFrameOrEos() {
        val pacer = LiveInputPacer()
        assertEquals(0L, pacer.waitMs(0))
        pacer.sent(640, 0)
        assertEquals(20L, pacer.waitMs(0))
        assertEquals(10L, pacer.waitMs(10_000_000))
        assertEquals(0L, pacer.waitMs(20_000_000))
    }

    @Test fun smallSchedulerJitterDoesNotAccumulateAcrossARecordedPhrase() {
        val pacer = LiveInputPacer()
        pacer.sent(640, 0)
        pacer.sent(640, 23_000_000)
        assertEquals(17L, pacer.waitMs(23_000_000)) // Remains aligned to 40ms, not 43ms.
    }

    @Test fun stalledNetworkCannotTriggerAnUnboundedCatchupBurst() {
        val pacer = LiveInputPacer()
        pacer.sent(640, 0)
        pacer.sent(640, 2_000_000_000)
        assertEquals(20L, pacer.waitMs(2_000_000_000))
        pacer.reset()
        assertEquals(0L, pacer.waitMs(2_000_000_000))
    }
}
