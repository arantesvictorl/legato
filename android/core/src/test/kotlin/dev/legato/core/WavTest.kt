package dev.legato.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WavTest {
    @Test fun sampleRate() = assertEquals(16_000, SAMPLE_RATE)
}
