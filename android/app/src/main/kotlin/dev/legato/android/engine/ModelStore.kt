package dev.legato.android.engine

import android.content.Context
import android.os.PowerManager
import dev.legato.android.R
import dev.legato.core.LocalModel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** One file of a model package and its exact size, which is how a finished download is told apart. */
data class ModelFile(val name: String, val bytes: Long)

val LocalModel.title: String
    get() = when (this) {
        LocalModel.PARAKEET_ULTRA -> "Parakeet Ultra"
        LocalModel.PARAKEET_V3 -> "Parakeet v3"
    }

/** Folder name under the models directory. */
val LocalModel.id: String
    get() = when (this) {
        LocalModel.PARAKEET_ULTRA -> "parakeet-ultra"
        LocalModel.PARAKEET_V3 -> "parakeet-v3"
    }

/** The Hugging Face repository the files come from. */
val LocalModel.repository: String
    get() = when (this) {
        LocalModel.PARAKEET_ULTRA -> "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8"
        LocalModel.PARAKEET_V3 -> "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8"
    }

val LocalModel.files: List<ModelFile>
    get() = when (this) {
        LocalModel.PARAKEET_ULTRA -> listOf(
            ModelFile("encoder.int8.onnx", 652_282_345),
            ModelFile("decoder.int8.onnx", 11_845_274),
            ModelFile("joiner.int8.onnx", 6_355_277),
            ModelFile("tokens.txt", 93_939),
        )
        LocalModel.PARAKEET_V3 -> listOf(
            ModelFile("encoder.int8.onnx", 652_282_294),
            ModelFile("decoder.int8.onnx", 11_845_274),
            ModelFile("joiner.int8.onnx", 6_355_277),
            ModelFile("tokens.txt", 93_939),
        )
    }

val LocalModel.totalBytes: Long get() = files.sumOf { it.bytes }

/** The download size, for the settings screen. */
val LocalModel.sizeLabel: String get() = "${(totalBytes + 500_000) / 1_000_000} MB"

/** Where a local model stands on disk. */
sealed interface ModelState {
    data object NotDownloaded : ModelState

    /** [progress] runs from 0 to 1; [bytes] of [totalBytes] are on disk. */
    data class Downloading(val progress: Float, val bytes: Long, val totalBytes: Long) : ModelState

    data object Ready : ModelState

    data class Failed(val message: String) : ModelState
}

/** Downloads the local speech models and knows which ones are on disk. */
class ModelStore(
    context: Context,
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
) {
    private val context = context.applicationContext
    private val root = File(this.context.filesDir, "models")
    private val lock = Any()
    private val jobs = HashMap<LocalModel, Job>()
    private val calls = HashMap<LocalModel, Call>()
    private val states = MutableStateFlow(LocalModel.entries.associateWith { onDisk(it) })

    // Which downloads the user asked for and has not taken back. See [resumeWanted].
    private val wanted = this.context.getSharedPreferences("model_downloads", Context.MODE_PRIVATE)

    val state: StateFlow<Map<LocalModel, ModelState>> = states.asStateFlow()

    fun state(model: LocalModel): ModelState = states.value[model] ?: ModelState.NotDownloaded

    fun directory(model: LocalModel): File = File(root, model.id)

    fun file(model: LocalModel, name: String): File = File(directory(model), name)

    /** True when every file of the model is on disk at its full size. */
    fun isDownloaded(model: LocalModel): Boolean =
        model.files.all { file(model, it.name).length() == it.bytes }

    /**
     * Fetches what is missing. Runs in the application's scope, so it carries on when the
     * screen that asked for it goes away, and picks up half-finished files where they stopped.
     */
    fun download(model: LocalModel) {
        synchronized(lock) {
            if (jobs[model]?.isActive == true) return
            if (isDownloaded(model)) {
                set(model, ModelState.Ready)
                return
            }
            wanted.edit().putBoolean(model.id, true).apply()
            set(model, ModelState.Downloading(progress(model, partialBytes(model)), partialBytes(model), model.totalBytes))
            lateinit var started: Job
            started = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                val wakeLock = acquireWakeLock()
                try {
                    fetch(model)
                    finish(model, started, ModelState.Ready)
                } catch (cancelled: CancellationException) {
                    // Stopped by the user. The partial files stay, for the next attempt to resume.
                    finish(model, started, onDisk(model))
                    throw cancelled
                } catch (failure: EngineException) {
                    finish(model, started, ModelState.Failed(failure.message ?: ""))
                } catch (_: Throwable) {
                    finish(model, started, ModelState.Failed(context.getString(R.string.model_download_failed)))
                } finally {
                    try {
                        if (wakeLock?.isHeld == true) wakeLock.release()
                    } catch (_: Exception) {
                    }
                }
            }
            jobs[model] = started
            started.start()
        }
    }

    /** Stops a download in progress. What was fetched so far is kept. */
    fun cancel(model: LocalModel) {
        synchronized(lock) {
            wanted.edit().remove(model.id).apply()
            jobs[model]?.cancel()
            // A read stuck on a dead connection only notices when its call is cancelled.
            calls[model]?.cancel()
        }
    }

    /** Stops any download and removes the model's files. */
    fun delete(model: LocalModel) {
        synchronized(lock) {
            jobs.remove(model)?.cancel()
            calls.remove(model)?.cancel()
            wanted.edit().remove(model.id).apply()
            directory(model).deleteRecursively()
            set(model, ModelState.NotDownloaded)
        }
    }

    /**
     * Starts again the downloads that were asked for and did not finish: Android freezes or
     * ends a process in the background, and nothing else brings a download back. For the
     * activity to call when it comes to the front. One that failed waits for "Try again".
     */
    fun resumeWanted() {
        for (model in LocalModel.entries) {
            if (!wanted.getBoolean(model.id, false)) continue
            if (isDownloaded(model)) {
                wanted.edit().remove(model.id).apply()
            } else if (state(model) !is ModelState.Failed) {
                download(model)
            }
        }
    }

    /** Looks at the disk again, for models with no download running. */
    fun refresh() {
        synchronized(lock) {
            for (model in LocalModel.entries) {
                if (jobs[model]?.isActive != true && state(model) !is ModelState.Failed) set(model, onDisk(model))
            }
        }
    }

    private fun onDisk(model: LocalModel): ModelState =
        if (isDownloaded(model)) ModelState.Ready else ModelState.NotDownloaded

    private fun set(model: LocalModel, value: ModelState) {
        states.update { it + (model to value) }
    }

    /** Records how a download ended, unless a newer one (or a delete) has taken its place. */
    private fun finish(model: LocalModel, job: Job, value: ModelState) {
        synchronized(lock) {
            if (jobs[model] !== job) return
            jobs.remove(model)
            calls.remove(model)
            set(model, value)
        }
    }

    private fun partialBytes(model: LocalModel): Long = model.files.sumOf { item ->
        val done = file(model, item.name)
        if (done.length() == item.bytes) item.bytes else minOf(file(model, item.name + PART).length(), item.bytes)
    }

    private fun progress(model: LocalModel, bytes: Long): Float =
        (bytes.toDouble() / model.totalBytes).toFloat().coerceIn(0f, 1f)

    private suspend fun CoroutineScope.fetch(model: LocalModel) {
        val directory = directory(model)
        directory.mkdirs()
        val missing = model.totalBytes - partialBytes(model)
        if (directory.usableSpace < missing + SPARE_BYTES) {
            throw EngineException(context.getString(R.string.model_no_space))
        }
        for (item in model.files) {
            val target = file(model, item.name)
            if (target.length() == item.bytes) continue
            target.delete()
            val part = file(model, item.name + PART)
            var failures = 0
            while (true) {
                ensureActive()
                val before = part.length()
                try {
                    fetchFile(model, item, part)
                    break
                } catch (failure: EngineException) {
                    throw failure
                } catch (failure: IOException) {
                    ensureActive()
                    // A dropped connection resumes from where it stopped. Give up only when
                    // several attempts in a row bring nothing new.
                    failures = if (part.length() > before) 0 else failures + 1
                    if (failures >= MAX_FAILURES) throw failure
                    delay(1000L * failures + 500)
                }
            }
            if (part.length() != item.bytes || !part.renameTo(target)) {
                part.delete()
                throw EngineException(context.getString(R.string.model_download_incomplete))
            }
        }
    }

    private fun CoroutineScope.fetchFile(model: LocalModel, item: ModelFile, part: File) {
        if (part.length() > item.bytes) part.delete()
        if (part.length() == item.bytes) return
        val existing = part.length()
        val request = Request.Builder()
            .url("https://huggingface.co/${model.repository}/resolve/main/${item.name}")
            .header("User-Agent", "Legato-Android")
            // Sizes are checked byte for byte, so the files must arrive as they are stored.
            .header("Accept-Encoding", "identity")
            .apply { if (existing > 0) header("Range", "bytes=$existing-") }
            .build()
        val call = client.newCall(request)
        synchronized(lock) { calls[model] = call }
        call.execute().use { response ->
            if (response.code == 416) {
                // The server will not continue this partial file; start it over.
                part.delete()
                throw IOException("HTTP 416")
            }
            if (!response.isSuccessful) {
                throw EngineException(context.getString(R.string.model_download_http, response.code))
            }
            val body = response.body ?: throw IOException("Empty answer")
            // 206 continues the partial file. A plain 200 sends the whole file again.
            val append = response.code == 206 && existing > 0
            val others = partialBytes(model) - minOf(existing, item.bytes)
            var written = if (append) existing else 0L
            var reported = 0L
            FileOutputStream(part, append).use { output ->
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    written += read
                    val now = System.currentTimeMillis()
                    if (now - reported >= 200) {
                        reported = now
                        val bytes = others + minOf(written, item.bytes)
                        set(model, ModelState.Downloading(progress(model, bytes), bytes, model.totalBytes))
                    }
                }
            }
        }
    }

    private fun acquireWakeLock(): PowerManager.WakeLock? = try {
        // Keeps the CPU awake so a large download does not stall when the screen turns off.
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legato:model-download").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_MS)
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val PART = ".part"
        const val MAX_FAILURES = 5
        const val SPARE_BYTES = 64L * 1024 * 1024
        const val WAKE_LOCK_MS = 60L * 60 * 1000
    }
}
