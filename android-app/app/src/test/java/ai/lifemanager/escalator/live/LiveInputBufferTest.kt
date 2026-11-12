package ai.lifemanager.escalator.live

import org.junit.Assert.*
import org.junit.Test

class LiveInputBufferTest {
    @Test fun controlMarkersCannotBypassTheFrameLimit() {
        val buffer = LiveInputBuffer()
        repeat(512) { buffer.end(0) }
        try { buffer.add(byteArrayOf(1, 0), 0); fail("Expected frame limit") } catch (_: IllegalStateException) { }
        try { buffer.end(0); fail("Expected frame limit") } catch (_: IllegalStateException) { }
        assertEquals(0, buffer.queuedBytes)
    }
    @Test fun startupKeepsEveryByteInOrderAndCopiesCaptureMemory() {
        val buffer = LiveInputBuffer()
        val first = ByteArray(3200) { (it % 127).toByte() }
        val expected = first.copyOf() + byteArrayOf(9, 0)
        buffer.add(first, 0); first.fill(0)
        buffer.add(byteArrayOf(9, 0), 1); buffer.end(2); buffer.markReady()
        val received = mutableListOf<Byte>()
        var ends = 0
        while (buffer.peek(100) != null) {
            val frame = buffer.peek(100)!!
            if (frame.pcm == null) ends++ else { assertTrue(frame.pcm.size <= 640); received.addAll(frame.pcm.toList()) }
            buffer.remove()
        }
        assertArrayEquals(expected, received.toByteArray())
        assertEquals(1, ends); assertEquals(0, buffer.queuedBytes); assertFalse(buffer.isStartup)
    }

    @Test fun overflowNeverReplacesTheBeginningWithTheLatestFragment() {
        val buffer = LiveInputBuffer()
        buffer.add(ByteArray(256000) { 7 }, 0)
        try { buffer.add(byteArrayOf(9, 0), 1); fail("Expected duration limit") } catch (_: IllegalStateException) { }
        assertEquals(256000, buffer.queuedBytes)
        assertEquals(7.toByte(), buffer.peek(2)!!.pcm!![0])
        buffer.clear(); assertNull(buffer.peek(2)); assertEquals(0, buffer.queuedBytes)
    }

    @Test fun startupExpiryIsNotResetByProviderReadiness() {
        val buffer = LiveInputBuffer()
        buffer.add(byteArrayOf(1, 0), 0); buffer.markReady()
        try { buffer.peek(10_001_000_000); fail("Expected original age limit") } catch (_: IllegalStateException) { }
    }

    @Test fun afterStartupDrainsOneSecondAndOneSecondAgeLimitsApply() {
        val buffer = LiveInputBuffer()
        buffer.markReady()
        buffer.add(ByteArray(32000), 0)
        try { buffer.add(byteArrayOf(1, 0), 0); fail("Expected steady-state limit") } catch (_: IllegalStateException) { }
        try { buffer.peek(1_001_000_000); fail("Expected steady-state age limit") } catch (_: IllegalStateException) { }
    }
}
