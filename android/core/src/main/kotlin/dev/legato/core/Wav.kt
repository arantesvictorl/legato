package dev.legato.core

/** Sample rate every recording is captured and stored at. */
const val SAMPLE_RATE = 16_000

/** 16 kHz mono 16-bit PCM, the format every speech engine here accepts. */
object Wav {
    private const val HEADER = 44

    fun encode(samples: FloatArray): ByteArray {
        val byteCount = samples.size * 2
        val out = ByteArray(HEADER + byteCount)
        var at = 0
        fun ascii(text: String) {
            for (c in text) out[at++] = c.code.toByte()
        }
        fun u32(value: Int) {
            for (shift in 0..24 step 8) out[at++] = (value ushr shift).toByte()
        }
        fun u16(value: Int) {
            out[at++] = value.toByte()
            out[at++] = (value ushr 8).toByte()
        }
        ascii("RIFF")
        u32(36 + byteCount)
        ascii("WAVEfmt ")
        u32(16)
        u16(1) // PCM
        u16(1) // mono
        u32(SAMPLE_RATE)
        u32(SAMPLE_RATE * 2)
        u16(2)
        u16(16)
        ascii("data")
        u32(byteCount)
        for (sample in samples) {
            // NaN would otherwise slip through the clamp; it is stored as silence.
            val clamped = if (sample.isNaN()) 0f else sample.coerceIn(-1f, 1f)
            u16((clamped * Short.MAX_VALUE).toInt())
        }
        return out
    }

    /** Reads back a file written by [encode]. */
    fun decode(bytes: ByteArray): FloatArray? {
        if (bytes.size < HEADER) return null
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        val count = (bytes.size - HEADER) / 2
        val samples = FloatArray(count)
        for (i in 0 until count) {
            val low = bytes[HEADER + i * 2].toInt() and 0xFF
            val high = bytes[HEADER + i * 2 + 1].toInt()
            samples[i] = ((high shl 8) or low).toFloat() / Short.MAX_VALUE
        }
        return samples
    }
}
