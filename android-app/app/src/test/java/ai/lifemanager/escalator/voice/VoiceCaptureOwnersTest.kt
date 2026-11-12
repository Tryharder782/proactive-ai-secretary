package ai.lifemanager.escalator.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceCaptureOwnersTest {
    @Test fun duplicateShowsAndHidesPromoteAndDemoteExactlyOnce() {
        val events = mutableListOf<String>()
        val capture = VoiceCaptureOwners({ events.add("promote") }, { events.add("demote") })
        val owner = Any()
        capture.acquire(owner); capture.acquire(owner); capture.release(owner); capture.release(owner); capture.close()
        assertEquals(listOf("promote", "demote"), events)
    }
    @Test fun closingOneWindowCannotDemoteAnotherWindow() {
        val events = mutableListOf<String>()
        val capture = VoiceCaptureOwners({ events.add("promote") }, { events.add("demote") })
        val first = Any(); val second = Any()
        capture.acquire(first); capture.acquire(second); capture.release(first)
        assertEquals(listOf("promote"), events)
        capture.release(second)
        assertEquals(listOf("promote", "demote"), events)
    }
    @Test fun promotionFailureDoesNotRetainAnOwnerAndCanBeRetried() {
        var denied = true; var stops = 0
        val capture = VoiceCaptureOwners({ if (denied) throw SecurityException() }, { stops++ })
        val owner = Any()
        try { capture.acquire(owner); fail("Expected denial") } catch (_: SecurityException) { }
        capture.release(owner); assertEquals(0, stops)
        denied = false; capture.acquire(owner); capture.close(); assertEquals(1, stops)
    }
    @Test fun destroyedServiceRejectsLateShowsAndIgnoresLateCloses() {
        var starts = 0; var stops = 0
        val capture = VoiceCaptureOwners({ starts++ }, { stops++ })
        val owner = Any()
        capture.acquire(owner); capture.close(); capture.close(); capture.release(owner)
        try { capture.acquire(Any()); fail("Expected closed owner fence") } catch (_: IllegalStateException) { }
        assertEquals(1, starts); assertEquals(1, stops)
    }
}
