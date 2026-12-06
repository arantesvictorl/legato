package dev.legato.android.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableSharedFlow

/** What Android answered about an install session. */
internal sealed interface InstallEvent {
    data object Success : InstallEvent

    /** The user said no to Android's confirmation. */
    data object Aborted : InstallEvent

    /** Android wants the user to agree first. [intent] opens its confirmation. */
    data class NeedsConfirmation(val intent: Intent) : InstallEvent

    data class Failure(val status: Int, val message: String?) : InstallEvent
}

/** The receiver is created by the system, so it reaches the updater through here. */
internal object InstallEvents {
    val flow = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 16)
}

/**
 * Hears back from the package installer, and from the system once a new version is in place.
 * Not exported: only this app and the system can reach it.
 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INSTALL_STATUS -> installStatus(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // The downloaded APK is of no use once it is the installed app.
                Updater.cleanUp(context)
                // A silent update only closes the app. Say that it worked.
                Updater.notifyUpdated(context)
            }
        }
    }

    private fun installStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android wants the user to confirm. The screen to show comes in the extras.
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) {
                    InstallEvents.flow.tryEmit(InstallEvent.Failure(PackageInstaller.STATUS_FAILURE, message))
                    return
                }
                // Android drops an activity started from the background without a word, so the
                // updater shows this: at once when the app is in front, otherwise when it returns.
                InstallEvents.flow.tryEmit(InstallEvent.NeedsConfirmation(confirm))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Updater.cleanUp(context)
                InstallEvents.flow.tryEmit(InstallEvent.Success)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallEvents.flow.tryEmit(InstallEvent.Aborted)
            else -> InstallEvents.flow.tryEmit(InstallEvent.Failure(status, message))
        }
    }

    companion object {
        /** Only ever sent through the PendingIntent the updater gives the package installer. */
        const val ACTION_INSTALL_STATUS = "dev.legato.android.update.INSTALL_STATUS"
    }
}
