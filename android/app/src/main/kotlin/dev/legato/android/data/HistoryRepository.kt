package dev.legato.android.data

import dev.legato.core.HistoryEntry
import dev.legato.core.HistoryStore
import java.io.File
import kotlinx.coroutines.flow.StateFlow

/** The dictation history for the screens: the list, and what a row can do. */
class HistoryRepository(directory: File) {
    /** The store underneath. The dictation controller writes through it. */
    val store = HistoryStore(directory)

    /** Dictations, newest first. Emits on every change. */
    val entries: StateFlow<List<HistoryEntry>> = store.flow

    fun entry(id: String): HistoryEntry? = store.entry(id)

    fun delete(id: String) = store.remove(id)

    fun clear() = store.removeAll()

    fun hasAudio(id: String): Boolean = store.hasAudio(id)

    /** The recording's WAV file, or null when it is gone. */
    fun audioFile(id: String): File? = if (store.hasAudio(id)) store.audioFile(id) else null

    /** The recording's samples (16 kHz mono). Reads the file: call it off the main thread. */
    fun loadAudio(id: String): FloatArray? = store.loadAudio(id)
}
