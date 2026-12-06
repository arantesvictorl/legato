package dev.legato.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.legato.core.SAMPLE_RATE
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Plays a saved dictation back. One at a time: starting another stops the first. */
class Player(private val scope: CoroutineScope) {
    private val lock = Any()
    private var job: Job? = null
    private val current = MutableStateFlow<String?>(null)

    /** The id passed to [play] for what is playing now, or null. */
    val playing: StateFlow<String?> = current.asStateFlow()

    /** Plays [samples] (16 kHz mono, -1..1). [id] is only reported back through [playing]. */
    fun play(id: String, samples: FloatArray) {
        synchronized(lock) {
            job?.cancel()
            current.value = id
            val started = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    playOut(samples)
                } catch (_: Exception) {
                    // Playback is a convenience; a device that refuses the track just stays silent.
                }
            }
            job = started
            started.invokeOnCompletion {
                synchronized(lock) {
                    if (job === started) {
                        job = null
                        current.value = null
                    }
                }
            }
            started.start()
        }
    }

    fun stop() {
        synchronized(lock) {
            job?.cancel()
            job = null
            current.value = null
        }
    }

    private suspend fun CoroutineScope.playOut(samples: FloatArray) {
        if (samples.isEmpty()) return
        val minimum = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
            .setBufferSizeInBytes(max(minimum, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            val chunk = ShortArray(2048)
            var position = 0
            while (position < samples.size && isActive) {
                val count = min(chunk.size, samples.size - position)
                for (index in 0 until count) {
                    chunk[index] = (samples[position + index].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                }
                var written = 0
                while (written < count && isActive) {
                    val result = track.write(chunk, written, count - written)
                    if (result < 0) return
                    written += result
                }
                position += count
            }
            if (!isActive) {
                track.pause()
                track.flush()
                return
            }
            // Everything is queued; let the tail play out before the track goes away.
            track.stop()
            val deadline = System.currentTimeMillis() + 2000
            while (isActive && track.playbackHeadPosition < samples.size && System.currentTimeMillis() < deadline) {
                delay(20)
            }
        } finally {
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }
}
