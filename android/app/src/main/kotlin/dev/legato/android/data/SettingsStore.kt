package dev.legato.android.data

import dev.legato.core.Settings
import dev.legato.core.SettingsCodec
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's settings, kept in one JSON file and shared by the app and the dictation service.
 * [firstRun] gives the settings to start from when there is no file yet.
 */
class SettingsStore(private val file: File, private val firstRun: () -> Settings = { Settings() }) {
    private val lock = Any()
    private val state = MutableStateFlow(load())

    val flow: StateFlow<Settings> = state.asStateFlow()

    val current: Settings get() = state.value

    /** Applies [transform] to the current settings, saves and returns the result. Safe from any thread. */
    fun update(transform: (Settings) -> Settings): Settings = synchronized(lock) {
        val changed = transform(state.value)
        if (changed != state.value) {
            state.value = changed
            save(changed)
        }
        changed
    }

    private fun load(): Settings = try {
        if (file.isFile) {
            SettingsCodec.decode(file.readText())
        } else {
            // Written at once, so what was picked for this phone stays picked if the phone changes.
            firstRun().also { save(it) }
        }
    } catch (_: Exception) {
        Settings()
    }

    private fun save(settings: Settings) {
        try {
            file.parentFile?.mkdirs()
            // Written beside the file and renamed over it, so a crash never leaves half a file.
            val temporary = File(file.parentFile, file.name + ".tmp")
            temporary.writeText(SettingsCodec.encode(settings))
            if (!temporary.renameTo(file)) {
                file.writeText(SettingsCodec.encode(settings))
                temporary.delete()
            }
        } catch (_: Exception) {
            // The settings in memory stay right; the next change writes the file again.
        }
    }
}
