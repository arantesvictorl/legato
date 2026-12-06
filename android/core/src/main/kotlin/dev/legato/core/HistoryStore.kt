package dev.legato.core

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class HistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    /** Epoch millis. */
    val date: Long = System.currentTimeMillis(),
    val text: String = "",
    /** Seconds of audio. */
    val duration: Double,
    val engine: String,
    val status: Status,
    val error: String? = null,
    /** Name of the recording inside the store's audio directory. */
    val audioFile: String = "$id.wav",
    /** Package name of the app the dictation was meant for. */
    val app: String? = null,
) {
    @Serializable
    enum class Status {
        @SerialName("ok") OK,
        @SerialName("failed") FAILED,
    }
}

/**
 * Dictations and their audio on disk. The audio is written before transcription starts,
 * so a failed or interrupted transcription can always be retried.
 */
class HistoryStore(val directory: File) {
    private val lock = Any()
    private val indexFile = File(directory, "history.json")
    private val audioDirectory = File(directory, "recordings")
    private var items: List<HistoryEntry> = emptyList()
    private val state = MutableStateFlow<List<HistoryEntry>>(emptyList())

    /** The dictations, newest first, for anything that wants to follow changes. */
    val flow: StateFlow<List<HistoryEntry>> = state.asStateFlow()

    /** A snapshot of the dictations, newest first. */
    val entries: List<HistoryEntry> get() = synchronized(lock) { items }

    init {
        audioDirectory.mkdirs()
        items = try {
            json.decodeFromString(serializer, indexFile.readText())
        } catch (_: Exception) {
            emptyList()
        }
        state.value = items
    }

    fun entry(id: String): HistoryEntry? = synchronized(lock) { items.firstOrNull { it.id == id } }

    fun audioFile(id: String): File {
        val name = entry(id)?.audioFile ?: "$id.wav"
        // Only the last path component counts, so an edited index cannot point outside the store.
        return File(audioDirectory, File(name).name)
    }

    fun hasAudio(id: String): Boolean = audioFile(id).isFile

    /** The recording's samples, or null when the audio is gone or unreadable. */
    fun loadAudio(id: String): FloatArray? = try {
        Wav.decode(audioFile(id).readBytes())
    } catch (_: Exception) {
        null
    }

    /**
     * Saves the audio and records the dictation as failed until a transcript arrives.
     * Throws when the audio cannot be written.
     */
    fun begin(samples: FloatArray, engine: String, error: String, app: String? = null): HistoryEntry {
        val entry = HistoryEntry(
            duration = samples.size.toDouble() / SAMPLE_RATE, engine = engine,
            status = HistoryEntry.Status.FAILED, error = error, app = app,
        )
        synchronized(lock) {
            audioDirectory.mkdirs()
            writeAtomically(File(audioDirectory, entry.audioFile), Wav.encode(samples))
            items = listOf(entry) + items
            save()
        }
        return entry
    }

    /** Applies [change] to the entry and returns the result, or null when it no longer exists. */
    fun update(id: String, change: (HistoryEntry) -> HistoryEntry): HistoryEntry? = synchronized(lock) {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized null
        // The id and the audio are what tie the entry to its recording.
        val changed = change(items[index]).copy(id = id, audioFile = items[index].audioFile)
        items = items.toMutableList().also { it[index] = changed }
        save()
        changed
    }

    /** Records the transcript of a dictation. */
    fun complete(id: String, text: String, engine: String? = null): HistoryEntry? = update(id) {
        it.copy(text = text, status = HistoryEntry.Status.OK, error = null, engine = engine ?: it.engine)
    }

    /** Records why a dictation has no transcript. The audio stays, so it can be retried. */
    fun fail(id: String, error: String): HistoryEntry? = update(id) {
        it.copy(status = HistoryEntry.Status.FAILED, error = error)
    }

    fun remove(id: String) {
        synchronized(lock) {
            val audio = audioFile(id)
            items = items.filter { it.id != id }
            audio.delete()
            save()
        }
    }

    fun removeAll() {
        synchronized(lock) {
            for (entry in items) audioFile(entry.id).delete()
            items = emptyList()
            save()
        }
    }

    /** Keeps the newest [limit] dictations. Failed ones are kept too: they are the ones worth retrying. */
    fun prune(limit: Int) {
        synchronized(lock) {
            val keep = limit.coerceAtLeast(0)
            if (items.size <= keep) return
            for (entry in items.drop(keep)) audioFile(entry.id).delete()
            items = items.take(keep)
            save()
        }
    }

    private fun save() {
        state.value = items
        try {
            writeAtomically(indexFile, json.encodeToString(serializer, items).toByteArray())
        } catch (_: Exception) {
            // The list in memory stays right; the next change writes the index again.
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val temporary = File(target.parentFile, target.name + ".tmp")
        temporary.writeBytes(bytes)
        if (!temporary.renameTo(target)) {
            target.writeBytes(bytes)
            temporary.delete()
        }
    }

    private companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
            prettyPrint = true
        }
        val serializer = ListSerializer(HistoryEntry.serializer())
    }
}
