package dev.legato.android.engine

import dev.legato.core.SAMPLE_RATE
import kotlin.math.abs
import kotlin.math.min

/** Shapes a recording into what the local model handles well. */
internal object AudioChunks {
    private const val MAX_SECONDS = 20
    private const val MIN_SECONDS = 8

    /**
     * The model degrades and eats memory on long clips, so a long dictation is cut into
     * pieces of 8 to 20 seconds, each cut placed at the quietest moment in reach.
     */
    fun split(samples: FloatArray, rate: Int = SAMPLE_RATE): List<FloatArray> {
        val longest = MAX_SECONDS * rate
        if (samples.size <= longest) return listOf(samples)
        val shortest = MIN_SECONDS * rate
        val frame = rate / 10
        val hop = frame / 2
        val chunks = ArrayList<FloatArray>()
        var start = 0
        while (samples.size - start > longest) {
            var cut = start + longest
            var quietest = Float.MAX_VALUE
            var position = start + shortest
            while (position + frame <= start + longest) {
                var energy = 0f
                for (index in position until position + frame) energy += samples[index] * samples[index]
                if (energy < quietest) {
                    quietest = energy
                    cut = position + hop
                }
                position += hop
            }
            chunks.add(samples.copyOfRange(start, cut))
            start = cut
        }
        chunks.add(samples.copyOfRange(start, samples.size))
        return chunks
    }

    /**
     * The model's front end mishears very quiet input, so a faint clip is brought up to a
     * normal level. The gain is capped: silence should stay close to silence.
     */
    fun normalized(samples: FloatArray): FloatArray {
        var peak = 0f
        for (sample in samples) {
            val size = abs(sample)
            if (size > peak) peak = size
        }
        if (peak < 0.002f || peak >= 0.25f) return samples
        val gain = min(0.5f / peak, 30f)
        return FloatArray(samples.size) { samples[it] * gain }
    }

    /** The model rejects clips under a second; pad instead of failing on a short word. */
    fun padded(samples: FloatArray, rate: Int = SAMPLE_RATE): FloatArray =
        if (samples.size >= rate) samples else samples.copyOf(rate)
}
