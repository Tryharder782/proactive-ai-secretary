package ai.lifemanager.escalator.live

import kotlin.math.sqrt

/**
 * Continuous acoustic gate for 16kHz signed 16-bit LE mono PCM.
 * Keeps a rolling pre-roll buffer of quiet frames so the first syllable is preserved once speech crosses threshold,
 * forwards active speech plus hangover silence for provider end-of-speech detection, and suppresses idle room noise.
 */
class SpeechStreamGate(
    private val preRollBytes: Int = 12_800, // 400ms at 16kHz 16-bit mono (32 bytes/ms)
    private val hangoverNs: Long = 1_400_000_000L,
    private val baseOpenRms: Double = 230.0,
    private val baseHoldRms: Double = 140.0,
    private val requiredTriggerFrames: Int = 2
) {
    private val preRoll = ArrayDeque<ByteArray>()
    private var preRollSize = 0
    private var active = false
    private var lastSpeechNs = 0L
    private var triggerStreak = 0
    private var noiseFloorRms = 80.0

    val isSpeakingOrHangover: Boolean
        get() = active

    @Synchronized
    fun process(pcm: ByteArray, nowNs: Long): List<ByteArray> {
        if (pcm.isEmpty()) return emptyList()
        val rms = computeRms(pcm)
        val openThreshold = maxOf(baseOpenRms, noiseFloorRms * 2.4)
        val holdThreshold = maxOf(baseHoldRms, noiseFloorRms * 1.6)

        if (active) {
            if (rms >= holdThreshold) {
                lastSpeechNs = nowNs
            }
            if (nowNs - lastSpeechNs <= hangoverNs) {
                return listOf(pcm)
            }
            active = false
            triggerStreak = 0
            pushPreRoll(pcm)
            return emptyList()
        }

        pushPreRoll(pcm)
        if (rms >= openThreshold) {
            triggerStreak += 1
            if (triggerStreak >= requiredTriggerFrames || rms >= openThreshold * 2.0) {
                active = true
                lastSpeechNs = nowNs
                triggerStreak = 0
                val burst = ArrayList<ByteArray>(preRoll.size)
                while (preRoll.isNotEmpty()) {
                    burst.add(preRoll.removeFirst())
                }
                preRollSize = 0
                return burst
            }
            return emptyList()
        }

        triggerStreak = 0
        noiseFloorRms = (noiseFloorRms * 0.95 + rms * 0.05).coerceIn(40.0, 420.0)
        return emptyList()
    }

    @Synchronized
    fun reset() {
        preRoll.clear()
        preRollSize = 0
        active = false
        lastSpeechNs = 0L
        triggerStreak = 0
    }

    private fun pushPreRoll(pcm: ByteArray) {
        val copy = pcm.copyOf()
        preRoll.addLast(copy)
        preRollSize += copy.size
        while (preRollSize > preRollBytes && preRoll.size > 1) {
            preRollSize -= preRoll.removeFirst().size
        }
    }

    companion object {
        fun computeRms(pcm: ByteArray): Double {
            val sampleCount = pcm.size / 2
            if (sampleCount == 0) return 0.0
            var sumSq = 0.0
            var i = 0
            while (i + 1 < pcm.size) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt() // signed high byte -> signed 16-bit LE
                val sample = ((hi shl 8) or lo).toDouble()
                sumSq += sample * sample
                i += 2
            }
            return sqrt(sumSq / sampleCount)
        }
    }
}
