package dev.legato.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTest {
    @Test fun sampleRate() = assertEquals(16_000, SAMPLE_RATE)

    @Test fun roundTrip() {
        val samples = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f)
        val decoded = Wav.decode(Wav.encode(samples))!!
        assertEquals(samples.size, decoded.size)
        for (i in samples.indices) assertTrue(abs(samples[i] - decoded[i]) < 0.001f)
    }

    @Test fun headerMatchesTheFormat() {
        val bytes = Wav.encode(floatArrayOf(0f, 2f, Float.NaN))
        assertEquals(44 + 6, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVEfmt ", String(bytes, 8, 8))
        assertEquals("data", String(bytes, 36, 4))
        fun u32(at: Int) = (0..3).sumOf { (bytes[at + it].toInt() and 0xFF) shl (8 * it) }
        assertEquals(36 + 6, u32(4))
        assertEquals(16_000, u32(24))
        assertEquals(32_000, u32(28))
        assertEquals(6, u32(40))
        val decoded = Wav.decode(bytes)!!
        assertEquals(1f, decoded[1], 0.0001f)
        assertEquals(0f, decoded[2], 0.0001f)
    }

    @Test fun rejectsWhatIsNotAWav() {
        assertNull(Wav.decode(ByteArray(10)))
        assertNull(Wav.decode(ByteArray(60)))
        assertEquals(0, Wav.decode(Wav.encode(FloatArray(0)))!!.size)
    }
}
