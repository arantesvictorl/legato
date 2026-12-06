package dev.legato.android.engine

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.legato.android.R
import dev.legato.android.data.SettingsStore
import dev.legato.core.EngineKind
import dev.legato.core.LocalModel
import dev.legato.core.SAMPLE_RATE
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The local speech model. Loading takes a few seconds and a good share of memory, so callers
 * load early, keep it around while dictating, and let it go after a while without use.
 */
class LocalEngine(
    context: Context,
    private val models: ModelStore,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    /** Whether the model is in memory. */
    enum class State { RESTING, LOADING, READY }

    private val context = context.applicationContext
    private val mutex = Mutex()
    // Touched only with the mutex held.
    private var recognizer: OfflineRecognizer? = null
    private var loaded: LocalModel? = null
    private val current = MutableStateFlow(State.RESTING)
    private val busy = AtomicInteger(0)
    private val timerLock = Any()
    private var unloadJob: Job? = null

    val state: StateFlow<State> = current.asStateFlow()

    /** Asked before an idle unload; return true to keep the model (a recording is running, say). */
    @Volatile var keepLoaded: () -> Boolean = { false }

    init {
        scope.launch {
            settings.flow
                .map { Triple(it.engine, it.localModel, it.unloadAfterMinutes) }
                .distinctUntilChanged()
                .collect { (engine, model, _) ->
                    // A model nobody is using any more should not sit in memory.
                    if (engine != EngineKind.LOCAL) unload() else unloadUnless(model)
                    scheduleUnload()
                }
        }
    }

    /** Loads [model] in the background if it is on disk. Never downloads. */
    fun warmUp(model: LocalModel) {
        if (!models.isDownloaded(model)) return
        scope.launch {
            try {
                mutex.withLock { ensureLoaded(model) }
            } catch (_: Throwable) {
                // The dictation that follows reports the failure.
            }
            scheduleUnload()
        }
    }

    /** The text of [samples] (16 kHz mono). Loads the model first when it is not in memory. */
    suspend fun transcribe(samples: FloatArray, model: LocalModel): String {
        busy.incrementAndGet()
        try {
            return mutex.withLock {
                val ready = ensureLoaded(model)
                // Native work cannot stop half-way; let it finish even if the caller gave up.
                withContext(Dispatchers.Default + NonCancellable) {
                    AudioChunks.split(samples)
                        .map { decode(ready, it) }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                }
            }
        } finally {
            busy.decrementAndGet()
            scheduleUnload()
        }
    }

    /** Frees the model's memory once nothing is using it. */
    fun unload() {
        scope.launch { mutex.withLock { release() } }
    }

    private fun unloadUnless(model: LocalModel) {
        scope.launch { mutex.withLock { if (loaded != null && loaded != model) release() } }
    }

    private fun scheduleUnload() {
        synchronized(timerLock) {
            unloadJob?.cancel()
            val minutes = settings.current.unloadAfterMinutes
            if (minutes <= 0) return
            unloadJob = scope.launch {
                delay(minutes * 60_000L)
                if (busy.get() > 0) return@launch
                if (keepLoaded()) {
                    scheduleUnload()
                    return@launch
                }
                mutex.withLock { if (busy.get() == 0) release() }
            }
        }
    }

    /** Call with the mutex held. */
    private suspend fun ensureLoaded(model: LocalModel): OfflineRecognizer {
        recognizer?.let { if (loaded == model) return it }
        if (!models.isDownloaded(model)) {
            throw EngineException(context.getString(R.string.dictation_model_missing), showInPill = true)
        }
        release()
        current.value = State.LOADING
        try {
            val created = withContext(Dispatchers.Default + NonCancellable) {
                val fresh = create(model)
                // One silent clip, so the first real dictation does not pay for the warm-up.
                try {
                    decode(fresh, FloatArray(SAMPLE_RATE))
                } catch (_: Throwable) {
                }
                fresh
            }
            recognizer = created
            loaded = model
            current.value = State.READY
            return created
        } catch (cancelled: CancellationException) {
            current.value = if (recognizer != null) State.READY else State.RESTING
            throw cancelled
        } catch (failure: Throwable) {
            current.value = State.RESTING
            throw EngineException(context.getString(R.string.dictation_model_load_failed), cause = failure)
        }
    }

    /** Call with the mutex held. */
    private fun release() {
        val old = recognizer
        recognizer = null
        loaded = null
        current.value = State.RESTING
        try {
            old?.release()
        } catch (_: Throwable) {
        }
    }

    private fun create(model: LocalModel): OfflineRecognizer {
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = models.file(model, "encoder.int8.onnx").absolutePath,
                    decoder = models.file(model, "decoder.int8.onnx").absolutePath,
                    joiner = models.file(model, "joiner.int8.onnx").absolutePath,
                ),
                tokens = models.file(model, "tokens.txt").absolutePath,
                modelType = "nemo_transducer",
                numThreads = min(4, Runtime.getRuntime().availableProcessors()),
            ),
        )
        return OfflineRecognizer(assetManager = null, config = config)
    }

    private fun decode(recognizer: OfflineRecognizer, samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(AudioChunks.padded(AudioChunks.normalized(samples)), SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }
}
