package dev.legato.android.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.legato.android.BuildConfig
import dev.legato.android.R
import dev.legato.core.ReleaseInfo
import dev.legato.core.UpdateCheck
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Finds new releases on GitHub, downloads the APK and installs it over the running app.
 *
 * The settings it needs come in as lambdas so it does not know where they are stored.
 * [getLastCheck] and [setLastCheck] hold the time of the last check, in epoch milliseconds.
 */
class Updater(
    context: Context,
    private val scope: CoroutineScope,
    http: OkHttpClient,
    private val autoCheckEnabled: () -> Boolean,
    private val getLastCheck: () -> Long,
    private val setLastCheck: (Long) -> Unit,
) {
    private val context: Context = context.applicationContext

    // The APK is about to be installed: never let a redirect take the download off HTTPS.
    private val client: OkHttpClient = http.newBuilder().followRedirects(true).followSslRedirects(false).build()
    private val prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The version of the running app, for the screen to show. */
    val installedVersion: String = BuildConfig.VERSION_NAME

    private val lock = Any()
    private var checking = false
    private var installJob: Job? = null

    // Each download gets a number. A cancelled one can no longer change the state.
    private var run = 0
    private var pending: ReleaseInfo? = null

    private var loudCheck = false
    @Volatile private var activeCall: Call? = null
    @Volatile private var sessionId = NO_SESSION

    // Android's confirmation for the open session, and whether it was put in front of the user.
    private var confirmation: Intent? = null
    private var confirmationShown = false
    private var foreground = false

    init {
        scope.launch { InstallEvents.flow.collect { onInstallEvent(it) } }
    }

    /**
     * Looks for a newer release. With [force] false this is the automatic check: it runs at most
     * every twelve hours, only when the user left it on, and says nothing when it fails.
     */
    fun check(force: Boolean = false) {
        if (!force && !automaticCheckDue()) return
        synchronized(lock) {
            if (isBusy(_state.value)) return
            if (force) {
                loudCheck = true
                _state.value = UpdateState.Checking
            }
            // A check already on its way answers this one too.
            if (checking) return
            checking = true
            if (!force) loudCheck = false
            scope.launch(Dispatchers.IO) { runCheck() }
        }
    }

    /** Downloads [info], checks it is really the next Legato, and hands it to Android. */
    fun downloadAndInstall(info: ReleaseInfo) {
        synchronized(lock) {
            if (isBusy(_state.value)) return
            if (!canInstallPackages()) {
                _state.value = UpdateState.NeedsPermission(info)
                return
            }
            val mine = ++run
            pending = info
            sessionId = NO_SESSION
            _state.value = UpdateState.Downloading(info, 0f)
            installJob = scope.launch(Dispatchers.IO) {
                try {
                    val file = download(info, mine)
                    step(mine, UpdateState.Verifying)
                    verify(file)
                    step(mine, UpdateState.Installing)
                    install(file, info, mine)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UpdateFailure) {
                    // Each new release deletes the one before it, so an offer seen a while ago
                    // may point at nothing. Look for the current one instead of failing on it.
                    if (e.gone) lookAgain(mine) else fail(mine, e.message ?: text(R.string.update_error_install), info)
                } catch (e: IOException) {
                    fail(mine, text(R.string.update_error_download), info)
                } catch (e: Exception) {
                    fail(mine, installError(e.message), info)
                }
            }
        }
    }

    /** Stops a download, or takes back an install Android has not finished. */
    fun cancel() {
        synchronized(lock) {
            when (val current = _state.value) {
                is UpdateState.Downloading -> {
                    run++
                    installJob?.cancel()
                    activeCall?.cancel()
                    _state.value = UpdateState.Available(current.info)
                }
                UpdateState.Installing, UpdateState.Confirming -> {
                    run++
                    installJob?.cancel()
                    val id = sessionId
                    sessionId = NO_SESSION
                    if (id != NO_SESSION) {
                        try {
                            context.packageManager.packageInstaller.abandonSession(id)
                        } catch (_: Exception) {
                        }
                    }
                    installEnded()
                    _state.value = afterInstallEnded()
                }
                else -> Unit
            }
        }
    }

    /** Puts Android's confirmation in front of the user again. For the button on the update screen. */
    fun confirm() {
        synchronized(lock) {
            if (_state.value == UpdateState.Confirming) showConfirmation()
        }
    }

    /**
     * For the activity to call as it comes to the front and leaves it. Android only lets an app
     * that is in front open the confirmation, so one that arrived meanwhile is shown on return.
     */
    fun setForeground(visible: Boolean) {
        synchronized(lock) { foreground = visible }
        if (visible) resume()
    }

    /**
     * For the update screen to call each time it comes back to the front. Carries on after the
     * user allowed installs in Settings, and notices an install that Android dropped quietly.
     */
    fun resume() {
        when (val current = _state.value) {
            is UpdateState.NeedsPermission -> if (canInstallPackages()) downloadAndInstall(current.info)
            UpdateState.Installing, UpdateState.Confirming -> {
                val id = sessionId
                if (id == NO_SESSION) return
                val gone = try {
                    context.packageManager.packageInstaller.getSessionInfo(id) == null
                } catch (_: Exception) {
                    false
                }
                synchronized(lock) {
                    if (!installing(_state.value) || sessionId != id) return
                    if (gone) {
                        installEnded()
                        _state.value = afterInstallEnded()
                    } else if (_state.value == UpdateState.Confirming && foreground && !confirmationShown) {
                        showConfirmation()
                    }
                }
            }
            else -> Unit
        }
    }

    /** False until the user allows "install unknown apps" for Legato. */
    fun canInstallPackages(): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (_: SecurityException) {
        false
    }

    /** The system page where the user allows Legato to install apps. Start it from an activity. */
    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))

    // Checking

    private fun automaticCheckDue(): Boolean {
        // A build from a laptop reports an old version; it should not be replaced by a release
        // on its own. "Check for updates" still works there.
        if (BuildConfig.DEBUG) return false
        if (!autoCheckEnabled()) return false
        // An update that was found and not installed yet is worth finding again on the next start:
        // Android may have restarted the app when the user allowed installs.
        if (prefs.getString(KEY_AVAILABLE, null) != null) return true
        val elapsed = System.currentTimeMillis() - getLastCheck()
        return elapsed < 0 || elapsed >= CHECK_INTERVAL_MS
    }

    private fun runCheck() {
        var found: ReleaseInfo? = null
        var error: String? = null
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=30")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", USER_AGENT)
                .build()
            val body = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw UpdateFailure(context.getString(R.string.update_error_server, response.code))
                response.body?.string() ?: ""
            }
            found = UpdateCheck.update(body, BuildConfig.VERSION_NAME)
            setLastCheck(System.currentTimeMillis())
            prefs.edit().putString(KEY_AVAILABLE, found?.version).apply()
        } catch (e: UpdateFailure) {
            error = e.message
        } catch (e: IOException) {
            error = text(R.string.update_error_network)
        } catch (e: Exception) {
            error = e.message ?: text(R.string.update_error_network)
        }

        val loud = synchronized(lock) {
            val asked = loudCheck
            loudCheck = false
            checking = false
            val release = found
            val failure = error
            if (!isBusy(_state.value)) {
                if (release != null) {
                    _state.value = UpdateState.Available(release)
                } else if (failure == null) {
                    _state.value = UpdateState.UpToDate
                } else if (asked) {
                    // Only someone who asked hears that the check failed.
                    _state.value = UpdateState.Failed(failure)
                }
            }
            asked
        }
        val release = found
        if (release != null && !loud && prefs.getString(KEY_NOTIFIED, null) != release.version) {
            if (notifyAvailable(release)) prefs.edit().putString(KEY_NOTIFIED, release.version).apply()
        }
    }

    // Downloading

    private suspend fun download(info: ReleaseInfo, mine: Int): File {
        val url = info.apkUrl.toHttpUrlOrNull()
        if (url == null || !url.isHttps) throw UpdateFailure(text(R.string.update_error_insecure))
        val directory = File(context.cacheDir, UPDATES_DIR)
        directory.deleteRecursively()
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("cannot create " + directory.path)
        val target = File(directory, safeName(info.apkName))

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", USER_AGENT)
            .build()
        val call = client.newCall(request)
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.request.url.isHttps) throw UpdateFailure(text(R.string.update_error_insecure))
                if (!response.isSuccessful) {
                    throw UpdateFailure(
                        context.getString(R.string.update_error_server, response.code),
                        gone = response.code == 404 || response.code == 410,
                    )
                }
                val body = response.body ?: throw IOException("empty answer")
                val length = body.contentLength()
                val total = if (length > 0) length else info.apkSize
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var shown = 0
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0) {
                                val percent = (done * 100 / total).toInt().coerceIn(0, 100)
                                if (percent != shown) {
                                    shown = percent
                                    step(mine, UpdateState.Downloading(info, percent / 100f))
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            activeCall = null
        }
        if (info.apkSize > 0 && target.length() != info.apkSize) throw UpdateFailure(text(R.string.update_error_incomplete))
        return target
    }

    // Verifying

    /**
     * Android refuses an update with another signature by itself. Checking first gives a clear
     * message, and keeps a file that is not Legato from ever reaching the installer.
     */
    private fun verify(file: File) {
        val manager = context.packageManager
        val archive = archiveInfo(file, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: archiveInfo(file, 0)
            ?: throw UpdateFailure(text(R.string.update_error_not_apk))
        if (archive.packageName != context.packageName) throw UpdateFailure(text(R.string.update_error_wrong_package))

        @Suppress("DEPRECATION")
        val installed = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (archive.longVersionCode <= installed.longVersionCode) throw UpdateFailure(text(R.string.update_error_not_newer))

        val ours = digests(installed.signingInfo?.apkContentsSigners)
        // Some Android versions do not fill signingInfo for a file on disk; the older flag does.
        @Suppress("DEPRECATION")
        val theirs = digests(archive.signingInfo?.apkContentsSigners)
            ?: digests(archiveInfo(file, PackageManager.GET_SIGNATURES)?.signatures)
        // When the certificates cannot be read here, the installer still compares them.
        if (ours == null || theirs == null || ours == theirs) return
        // A rotated key is fine as long as the new APK proves it descends from ours.
        val lineage = digests(history(archive.signingInfo))
        if (lineage != null && lineage.containsAll(ours)) return
        throw UpdateFailure(text(R.string.update_error_signature))
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(file: File, flags: Int): PackageInfo? = try {
        context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
    } catch (_: Exception) {
        null
    }

    private fun history(info: SigningInfo?): Array<Signature>? =
        if (info == null || info.hasMultipleSigners()) null else info.signingCertificateHistory

    private fun digests(signatures: Array<Signature>?): Set<String>? {
        if (signatures == null || signatures.isEmpty()) return null
        val result = HashSet<String>()
        for (signature in signatures) {
            val hash = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            result.add(hash.joinToString("") { "%02x".format(it) })
        }
        return result
    }

    // Installing

    private fun install(file: File, info: ReleaseInfo, mine: Int) {
        val installer = context.packageManager.packageInstaller
        // Sessions left behind by an earlier try only take up space.
        for (old in installer.mySessions) {
            try {
                installer.abandonSession(old.sessionId)
            } catch (_: Exception) {
            }
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(file.length())
        params.setInstallReason(PackageManager.INSTALL_REASON_USER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // An app updating itself may skip the confirmation. Android decides; when it says no,
            // the receiver gets STATUS_PENDING_USER_ACTION and shows the usual dialog.
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER)
        }
        val id = installer.createSession(params)
        sessionId = id
        try {
            installer.openSession(id).use { session ->
                session.openWrite("legato.apk", 0, file.length()).use { output ->
                    file.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
                    session.fsync(output)
                }
                val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_INSTALL_STATUS)
                // The installer adds the result to the intent, so from Android 12 it has to be mutable.
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
                val callback = PendingIntent.getBroadcast(context, id, intent, flags)
                synchronized(lock) {
                    // Cancelled while the file was being copied: Android must not get it.
                    if (mine != run) throw CancellationException("update cancelled")
                    // Android ends this process when it replaces the app, so what the next one
                    // needs to know has to be on disk before that can happen.
                    prefs.edit().putString(KEY_INSTALLING, info.version).commit()
                    session.commit(callback.intentSender)
                }
            }
        } catch (e: Exception) {
            try {
                installer.abandonSession(id)
            } catch (_: Exception) {
            }
            prefs.edit().remove(KEY_INSTALLING).apply()
            throw e
        }
    }

    private fun onInstallEvent(event: InstallEvent) {
        var notice: ReleaseInfo? = null
        synchronized(lock) {
            if (!installing(_state.value)) return
            if (event is InstallEvent.NeedsConfirmation) {
                confirmation = event.intent
                confirmationShown = false
                _state.value = UpdateState.Confirming
                // Left the app during the download: a notice brings the user back to confirm.
                if (foreground) showConfirmation() else notice = pending
                return@synchronized
            }
            // The next process reads the mark after a success; any other ending clears it.
            if (event == InstallEvent.Success) confirmation = null else installEnded()
            _state.value = when (event) {
                // Android replaces the app right after this, so it is rarely seen.
                InstallEvent.Success -> UpdateState.UpToDate
                InstallEvent.Aborted -> afterInstallEnded()
                is InstallEvent.Failure -> UpdateState.Failed(
                    when (event.status) {
                        PackageInstaller.STATUS_FAILURE_STORAGE -> text(R.string.update_error_storage)
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> text(R.string.update_error_blocked)
                        else -> installError(event.message)
                    },
                    pending,
                )
                is InstallEvent.NeedsConfirmation -> UpdateState.Confirming
            }
        }
        val info = notice
        if (info != null) {
            notify(
                context, NOTIFICATION_ID,
                context.getString(R.string.update_confirm_notification, info.version),
                text(R.string.update_confirm_notification_text),
                showUpdate = true,
            )
        }
    }

    /** Opens Android's confirmation. Call with [lock] held, and only while the app is in front. */
    private fun showConfirmation() {
        val intent = confirmation ?: return
        try {
            context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            confirmationShown = true
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        } catch (e: Exception) {
            installEnded()
            _state.value = UpdateState.Failed(installError(e.message), pending)
        }
    }

    /** Forgets what belonged to an install that did not replace the app. Call with [lock] held. */
    private fun installEnded() {
        confirmation = null
        confirmationShown = false
        prefs.edit().remove(KEY_INSTALLING).apply()
    }

    /** The update is still there to install when the user backs out of Android's confirmation. */
    private fun afterInstallEnded(): UpdateState {
        val info = pending
        return if (info != null) UpdateState.Available(info) else UpdateState.Idle
    }

    // Notification

    private fun notifyAvailable(info: ReleaseInfo): Boolean = notify(
        context, NOTIFICATION_ID,
        context.getString(R.string.update_available, info.version),
        text(R.string.update_notification_text),
        showUpdate = true,
    )

    // State

    private fun isBusy(state: UpdateState): Boolean =
        state is UpdateState.Downloading || state == UpdateState.Verifying || installing(state)

    /** True from the moment Android has the file until it answers. */
    private fun installing(state: UpdateState): Boolean =
        state == UpdateState.Installing || state == UpdateState.Confirming

    /** Moves a download along, unless it was cancelled in the meantime. */
    private fun step(mine: Int, next: UpdateState) {
        synchronized(lock) {
            if (mine != run) throw CancellationException("update cancelled")
            _state.value = next
        }
    }

    private fun fail(mine: Int, message: String, info: ReleaseInfo) {
        synchronized(lock) {
            if (mine == run) _state.value = UpdateState.Failed(message, info)
        }
    }

    /** The release is no longer there to download: drop the offer and ask GitHub what is. */
    private fun lookAgain(mine: Int) {
        synchronized(lock) {
            if (mine != run) return
            pending = null
            _state.value = UpdateState.Idle
        }
        check(force = true)
    }

    private fun installError(detail: String?): String =
        if (detail.isNullOrBlank()) text(R.string.update_error_install)
        else context.getString(R.string.update_error_install_detail, detail)

    private fun text(id: Int): String = context.getString(id)

    /** The asset name comes from the network; keep it a plain file name inside our folder. */
    private fun safeName(name: String): String {
        val cleaned = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.')
        return if (cleaned.endsWith(".apk", ignoreCase = true) && cleaned.length > 4) cleaned else "Legato-update.apk"
    }

    /** [gone] marks a download address that answered "not found". */
    private class UpdateFailure(message: String, val gone: Boolean = false) : Exception(message)

    companion object {
        /**
         * Boolean extra on the launcher intent when the user taps the update notification.
         * The activity that receives it (in onCreate and onNewIntent) opens the update screen.
         */
        const val EXTRA_SHOW_UPDATE = "dev.legato.android.extra.SHOW_UPDATE"
        const val CHANNEL_ID = "updates"
        const val NOTIFICATION_ID = 4201
        private const val UPDATED_NOTIFICATION_ID = 4202

        private const val PREFS = "legato_update"
        private const val KEY_AVAILABLE = "available"
        private const val KEY_NOTIFIED = "notified"
        private const val KEY_INSTALLING = "installing"
        private const val UPDATES_DIR = "updates"
        private const val CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000
        private const val NO_SESSION = -1
        private const val COBALT = 0xFF2447E0.toInt()
        private const val USER_AGENT = "Legato-Android/" + BuildConfig.VERSION_NAME

        /** Removes downloaded APKs and the "update available" notification. */
        fun cleanUp(context: Context) {
            val app = context.applicationContext
            try {
                File(app.cacheDir, UPDATES_DIR).deleteRecursively()
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_AVAILABLE).apply()
                app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }

        /**
         * For the receiver, in the first process of a new version: says the update worked, when
         * it was this updater that started it. Android shows nothing after a silent install.
         */
        fun notifyUpdated(context: Context) {
            val app = context.applicationContext
            try {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                if (prefs.getString(KEY_INSTALLING, null) == null) return
                prefs.edit().remove(KEY_INSTALLING).apply()
                notify(
                    app, UPDATED_NOTIFICATION_ID,
                    app.getString(R.string.update_done_notification, BuildConfig.VERSION_NAME),
                    app.getString(R.string.update_done_notification_text),
                    showUpdate = false,
                )
            } catch (_: Exception) {
            }
        }

        /**
         * Posts a notice on the updates channel that opens the app, on the update screen with
         * [showUpdate]. False when notifications are off or refused.
         */
        private fun notify(context: Context, id: Int, title: String, text: String, showUpdate: Boolean): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            if (!manager.areNotificationsEnabled()) return false
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
            if (showUpdate) launch.putExtra(EXTRA_SHOW_UPDATE, true)
            launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return try {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.update_notification_channel),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
                // Extras do not tell two PendingIntents apart; the request code does.
                val tap = PendingIntent.getActivity(
                    context, id, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notification = Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_legato_mark)
                    .setColor(COBALT)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .build()
                manager.notify(id, notification)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
