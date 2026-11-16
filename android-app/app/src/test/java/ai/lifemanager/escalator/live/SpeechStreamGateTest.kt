package ai.lifemanager.escalator.live

import org.junit.Assert.*
import org.junit.Test

class SpeechStreamGateTest {
    private fun frameWithAmplitude(amplitude: Int): ByteArray {
        val bytes = ByteArray(640)
        val lo = (amplitude and 0xFF).toByte()
        val hi = ((amplitude shr 8) and 0xFF).toByte()
        var i = 0
        while (i < bytes.size) {
            bytes[i] = lo
            bytes[i + 1] = hi
            i += 2
        }
        return bytes
    }

    @Test
    fun suppressesQuietRoomNoiseAndFlushPreRollOnSustainedSpeech() {
        val gate = SpeechStreamGate(preRollBytes = 2560, hangoverNs = 200_000_000L)
        val quiet = frameWithAmplitude(60)
        val speech = frameWithAmplitude(320)

        assertTrue(gate.process(quiet, 10_000_000L).isEmpty())
        assertTrue(gate.process(quiet, 30_000_000L).isEmpty())
        assertFalse(gate.isSpeakingOrHangover)

        // First moderate speech frame arms trigger streak; second flushes pre-roll + speech.
        assertTrue(gate.process(speech, 50_000_000L).isEmpty())
        val burst = gate.process(speech, 70_000_000L)
        assertEquals(4, burst.size)
        assertTrue(gate.isSpeakingOrHangover)

        // Loud onset (>= 2x openThreshold) opens immediately without waiting for second frame.
        gate.reset()
        assertEquals(1, gate.process(frameWithAmplitude(700), 90_000_000L).size)
        assertTrue(gate.isSpeakingOrHangover)

        // During hangover window quiet frames still flow so provider VAD sees end-of-speech cleanly.
        assertEquals(1, gate.process(quiet, 200_000_000L).size)
        // After hangover expires, gate closes again and stays silent.
        assertTrue(gate.process(quiet, 350_000_000L).isEmpty())
        assertFalse(gate.isSpeakingOrHangover)
    }

    @Test
    fun singleShortClickDoesNotTriggerSpeechStream() {
        val gate = SpeechStreamGate()
        assertTrue(gate.process(frameWithAmplitude(320), 10_000_000L).isEmpty())
        assertTrue(gate.process(frameWithAmplitude(40), 30_000_000L).isEmpty())
        assertFalse(gate.isSpeakingOrHangover)
    }

    @Test
    fun resetClearsActiveSpeechAndPreRoll() {
        val gate = SpeechStreamGate()
        gate.process(frameWithAmplitude(700), 10_000_000L)
        gate.process(frameWithAmplitude(700), 30_000_000L)
        assertTrue(gate.isSpeakingOrHangover)

        gate.reset()
        assertFalse(gate.isSpeakingOrHangover)
        assertTrue(gate.process(frameWithAmplitude(50), 50_000_000L).isEmpty())
    }
}
