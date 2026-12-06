package dev.legato.android.update

import dev.legato.core.ReleaseInfo

/** Where the updater is. A screen renders exactly one of these. */
sealed interface UpdateState {
    /** Nothing checked yet in this process. */
    data object Idle : UpdateState

    /** A check the user asked for is running. Automatic checks stay invisible. */
    data object Checking : UpdateState

    data object UpToDate : UpdateState

    data class Available(val info: ReleaseInfo) : UpdateState

    /** [progress] goes from 0 to 1. */
    data class Downloading(val info: ReleaseInfo, val progress: Float) : UpdateState

    data object Verifying : UpdateState

    /** Handed to Android, which replaces the app (and ends this process) when it is done. */
    data object Installing : UpdateState

    /** Android waits for the user to agree in its own dialog. See [Updater.confirm]. */
    data object Confirming : UpdateState

    /** The user has to allow Legato to install apps, once. See [Updater.permissionIntent]. */
    data class NeedsPermission(val info: ReleaseInfo) : UpdateState

    /** [info] is the release that failed to install, when there is one to try again. */
    data class Failed(val message: String, val info: ReleaseInfo? = null) : UpdateState
}
