package dev.legato.android.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import dev.legato.android.R
import dev.legato.android.ui.pill.PILL_BAR_COUNT
import dev.legato.core.SAMPLE_RATE
import kotlin.math.log10
import kotlin.math.max
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why a recording could not start. The message is ready to show in the pill. */
class RecorderException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NO_PERMISSION, UNAVAILABLE, BUSY }
}

/** Captures the microphone and hands back 16 kHz mono samples. */
class Recorder(context: Context) {
    private val context = context.applicationContext
    private val lock = Any()
    private var session: Session? = null
    private val bars = MutableStateFlow(FloatArray(PILL_BAR_COUNT))

    /** The last [PILL_BAR_COUNT] loudness readings from 0 to 1, oldest first. A new array on each reading. */
    val levels: StateFlow<FloatArray> = bars.asStateFlow()

    /** Called on the capture thread when a recording reaches [MAX_SECONDS]. Capture has already stopped. */
    @Volatile var onLimit: (() -> Unit)? = null

    val isRecording: Boolean get() = synchronized(lock) { session != null }

    /** Starts capturing. Throws [RecorderException] when the microphone cannot be used. */
    @SuppressLint("MissingPermission")
    fun start() {
        synchronized(lock) {
            if (session != null) return
            if (!hasPermission(context)) {
                throw RecorderException(
                    RecorderException.Reason.NO_PERMISSION, context.getString(R.string.dictation_mic_off))
            }
            val minimum = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) throw unavailable()
            val record = try {
                // Tuned for speech recognition: no gain control or noise suppression rewriting the voice.
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minimum * 2, 8192))
            } catch (_: Exception) {
                throw unavailable()
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw unavailable()
            }
            try {
                record.startRecording()
            } catch (_: Exception) {
                record.release()
                throw unavailable()
            }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                // Another app holds the microphone (a call, for one) and the system refused.
                record.release()
                throw RecorderException(RecorderException.Reason.BUSY, context.getString(R.string.dictation_mic_busy))
            }
            bars.value = FloatArray(PILL_BAR_COUNT)
            val started = Session(record)
            session = started
            started.thread = Thread({ capture(started) }, "legato-recorder").also { it.start() }
        }
    }

    /** Stops and returns everything captured. Empty when nothing was being recorded. */
    fun stop(): FloatArray {
        val ended = synchronized(lock) {
            val current = session
            session = null
            current
        } ?: return FloatArray(0)
        ended.running = false
        try {
            // Unblocks the capture thread's read.
            ended.record.stop()
        } catch (_: Exception) {
        }
        try {
            ended.thread?.join(1000)
        } catch (_: InterruptedException) {
        }
        try {
            ended.record.release()
        } catch (_: Exception) {
        }
        bars.value = FloatArray(PILL_BAR_COUNT)
        return ended.samples()
    }

    /** Stops and throws away what was captured. */
    fun cancel() {
        stop()
    }

    private fun capture(session: Session) {
        val buffer = ShortArray(READ_SAMPLES)
        var peak = 0f
        var pending = 0
        while (session.running) {
            val read = try {
                session.record.read(buffer, 0, buffer.size)
            } catch (_: Exception) {
                -1
            }
            if (read < 0) break
            if (read == 0) continue
            var sum = 0.0
            for (index in 0 until read) {
                val sample = buffer[index] / 32768f
                sum += sample * sample
            }
            val full = session.append(buffer, read)
            val decibels = 10 * log10(max(sum / read, 1e-10))
            // Report the loudest moment of each ~90 ms, a pace the eye can follow.
            peak = max(peak, ((decibels + 52) / 40).coerceIn(0.0, 1.0).toFloat())
            pending += read
            if (pending >= LEVEL_SAMPLES) {
                val previous = bars.value
                val next = FloatArray(PILL_BAR_COUNT)
                System.arraycopy(previous, 1, next, 0, PILL_BAR_COUNT - 1)
                next[PILL_BAR_COUNT - 1] = peak
                // A reading that lands after stop() must not repaint bars that were just cleared.
                if (session.running) bars.value = next
                peak = 0f
                pending = 0
            }
            if (full) {
                // What was captured stays in the session until stop() collects it.
                session.running = false
                onLimit?.invoke()
            }
        }
    }

    private fun unavailable() =
        RecorderException(RecorderException.Reason.UNAVAILABLE, context.getString(R.string.dictation_no_microphone))

    private class Session(val record: AudioRecord) {
        @Volatile var running = true
        @Volatile var thread: Thread? = null
        private val chunks = ArrayList<ShortArray>()
        private var count = 0

        /** Keeps [length] samples. Returns true once the recording is as long as it may get. */
        @Synchronized
        fun append(buffer: ShortArray, length: Int): Boolean {
            val room = MAX_SECONDS * SAMPLE_RATE - count
            val take = minOf(length, room)
            if (take > 0) {
                chunks.add(buffer.copyOf(take))
                count += take
            }
            return count >= MAX_SECONDS * SAMPLE_RATE
        }

        @Synchronized
        fun samples(): FloatArray {
            val out = FloatArray(count)
            var position = 0
            for (chunk in chunks) {
                for (value in chunk) out[position++] = value / 32768f
            }
            return out
        }
    }

    companion object {
        /** A recording stops by itself at this length. */
        const val MAX_SECONDS = 600

        private const val READ_SAMPLES = SAMPLE_RATE * 30 / 1000
        private const val LEVEL_SAMPLES = SAMPLE_RATE * 90 / 1000

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }
}
