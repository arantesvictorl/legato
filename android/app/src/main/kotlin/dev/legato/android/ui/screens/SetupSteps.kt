package dev.legato.android.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.a11y.LegatoAccessibilityService
import dev.legato.android.data.Secrets
import dev.legato.android.engine.ModelState
import dev.legato.android.engine.sizeLabel
import dev.legato.android.engine.title
import dev.legato.android.ui.components.FieldRow
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.LocalResumeTick
import dev.legato.android.ui.components.Note
import dev.legato.android.ui.components.RowDivider
import dev.legato.android.ui.components.StepRow
import dev.legato.android.ui.components.SwitchRow
import dev.legato.core.EngineKind
import dev.legato.core.Settings
import kotlinx.coroutines.delay

// After the process starts, the system connects the service a moment later than the screen shows.
private const val SERVICE_GRACE_MS = 2500L

// Android answers a request it will not show a dialog for faster than anyone can tap one away.
private const val NO_DIALOG_MS = 500L

// The API key sits outside Settings. Counts its edits, so the checklist reads it again.
private var apiKeyEdits by mutableIntStateOf(0)

/** Starts [intent] if something on the phone can show it. A missing settings page is not worth a crash. */
internal fun Context.openActivity(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: Exception) {
    }
}

/** This app's page in the system settings, where a refused permission can be switched back on. */
internal fun appInfoIntent(context: Context): Intent =
    Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

internal fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** Whether the things dictation cannot work without are in place: microphone, the service, an engine. */
@Composable
internal fun setupComplete(settings: Settings): Boolean {
    val context = LocalContext.current
    val tick = LocalResumeTick.current
    val connected by LegatoAccessibilityService.connected.collectAsState()
    val models by Graph.models.state.collectAsState()
    val microphone = remember(tick) { isGranted(context, Manifest.permission.RECORD_AUDIO) }
    val enabled = remember(tick, connected) { LegatoAccessibilityService.isEnabled(context) }
    val service = enabled && !serviceStalled(enabled, connected)
    val engine = if (settings.engine == EngineKind.API) {
        val hasKey = remember(apiKeyEdits) { Graph.secrets.has(Secrets.API_KEY) }
        apiReady(settings, hasKey)
    } else {
        models[settings.localModel] == ModelState.Ready
    }
    return microphone && service && engine
}

/**
 * True when the service is switched on in the system but is not running here, and that has
 * lasted: the system leaves a service that keeps failing in its list of enabled ones.
 */
@Composable
private fun serviceStalled(enabled: Boolean, connected: Boolean): Boolean {
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, connected) {
        stalled = false
        if (enabled && !connected) {
            delay(SERVICE_GRACE_MS)
            stalled = true
        }
    }
    return stalled && enabled && !connected
}

/** The hosted services that refuse a request without a key. A server of one's own may not ask for one. */
internal fun needsKey(address: String): Boolean {
    val host = try {
        Uri.parse(address.trim()).host?.lowercase()
    } catch (_: Exception) {
        null
    }
    return host == "api.groq.com" || host == "api.openai.com"
}

/** Whether the API engine has what a request needs: where to send it, which model, and the key. */
internal fun apiReady(settings: Settings, hasKey: Boolean): Boolean =
    settings.apiBaseURL.isNotBlank() && settings.apiModel.isNotBlank() && (hasKey || !needsKey(settings.apiBaseURL))

private fun Context.activity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * A checklist row for a runtime permission. The button asks for as long as Android still
 * shows its dialog; once it no longer does (the user refused for good), the button opens the
 * app's settings page instead.
 */
@Composable
private fun PermissionStep(permission: String, title: String, detail: String) {
    val context = LocalContext.current
    val tick = LocalResumeTick.current
    var answers by remember { mutableIntStateOf(0) }
    var refused by rememberSaveable { mutableStateOf(false) }
    // Android does not say whether it showed its dialog. What it tells before and after the
    // request, and how long the answer took, is enough to work it out.
    var rationaleBefore by rememberSaveable { mutableStateOf(false) }
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    var unexplained by rememberSaveable { mutableIntStateOf(0) }
    val rationale = { context.activity()?.shouldShowRequestPermissionRationale(permission) == true }
    val granted = remember(tick, answers) { isGranted(context, permission) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) {
            val instant = SystemClock.elapsedRealtime() - askedAt < NO_DIALOG_MS
            when {
                // A first "Don't allow": Android will ask again, so the button keeps asking.
                rationale() -> unexplained = 0
                // The second one. From here on Android answers no by itself.
                rationaleBefore -> refused = true
                // No dialog came up at all. Go where the permission can still be given, so
                // this tap did something.
                instant -> {
                    refused = true
                    context.openActivity(appInfoIntent(context))
                }
                // The dialog was dismissed without an answer, which does not count as a
                // refusal. A second time in a row is more likely a slow phone with no dialog.
                unexplained >= 1 -> refused = true
                else -> unexplained += 1
            }
        }
        answers += 1
    }
    StepRow(
        done = granted,
        title = title,
        detail = detail,
        button = stringResource(if (refused) R.string.action_open_settings else R.string.action_allow),
        onClick = {
            if (refused) {
                context.openActivity(appInfoIntent(context))
            } else {
                rationaleBefore = rationale()
                askedAt = SystemClock.elapsedRealtime()
                request.launch(permission)
            }
        },
    )
}

/**
 * The setup checklist, as rows for a section: microphone, the accessibility service behind
 * the bubble, the speech model, and notifications for update notices.
 *
 * [full] is the first-run version: it always shows the model row and offers the API route.
 * Otherwise the model row shows only while something is still missing, like on the Mac.
 */
@Composable
internal fun ColumnScope.SetupSteps(settings: Settings, full: Boolean) {
    val context = LocalContext.current
    val tick = LocalResumeTick.current

    PermissionStep(
        permission = Manifest.permission.RECORD_AUDIO,
        title = stringResource(R.string.step_microphone),
        detail = stringResource(R.string.step_microphone_detail),
    )
    RowDivider()

    val connected by LegatoAccessibilityService.connected.collectAsState()
    val service = remember(tick, connected) { LegatoAccessibilityService.isEnabled(context) }
    val stalled = serviceStalled(service, connected)
    StepRow(
        done = service && !stalled,
        title = stringResource(R.string.step_bubble),
        detail = when {
            stalled -> stringResource(R.string.step_bubble_stopped)
            // The system page opens a level above the switch; say the way down while it matters.
            !service -> stringResource(R.string.step_bubble_detail) + " " + stringResource(R.string.step_bubble_path)
            else -> stringResource(R.string.step_bubble_detail)
        },
        button = stringResource(R.string.action_open_settings),
        onClick = { context.openActivity(accessibilitySettingsIntent(context)) },
        error = stalled,
    )
    // Android 13 and later lock accessibility for apps installed from outside a store until
    // the user lifts the restriction on the app's own page. A hint under the step, not a step
    // of its own: most people never need it.
    if (!service && Build.VERSION.SDK_INT >= 33) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 52.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.step_restricted_detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            LegatoButton(
                stringResource(R.string.action_app_info),
                onClick = { context.openActivity(appInfoIntent(context)) },
            )
        }
    }

    val models by Graph.models.state.collectAsState()
    val model = settings.localModel
    val state = models[model] ?: ModelState.NotDownloaded
    if (settings.engine == EngineKind.LOCAL && (full || state != ModelState.Ready)) {
        RowDivider()
        StepRow(
            done = state == ModelState.Ready,
            title = stringResource(R.string.step_model),
            detail = when (state) {
                is ModelState.NotDownloaded -> stringResource(R.string.step_model_detail, model.title, model.sizeLabel)
                is ModelState.Downloading -> stringResource(R.string.step_model_downloading, (state.progress * 100).toInt())
                is ModelState.Ready -> model.title
                is ModelState.Failed -> state.message
            },
            button = stringResource(if (state is ModelState.Failed) R.string.action_try_again else R.string.action_download),
            onClick = { Graph.models.download(model) },
            busy = (state as? ModelState.Downloading)?.progress,
        )
    }
    if (full) {
        RowDivider()
        ApiRoute(settings)
    }

    if (Build.VERSION.SDK_INT >= 33) {
        RowDivider()
        PermissionStep(
            permission = Manifest.permission.POST_NOTIFICATIONS,
            title = stringResource(R.string.step_notifications),
            detail = stringResource(R.string.step_notifications_detail),
        )
    }
}

/** First run only: skip the download and transcribe with an API instead. */
@Composable
private fun ColumnScope.ApiRoute(settings: Settings) {
    val api = settings.engine == EngineKind.API
    SwitchRow(
        title = stringResource(R.string.step_api_instead),
        detail = stringResource(R.string.step_api_instead_detail),
        checked = api,
        onCheckedChange = { on ->
            Graph.settings.update { it.copy(engine = if (on) EngineKind.API else EngineKind.LOCAL) }
        },
    )
    if (api) {
        RowDivider()
        ApiFields(settings)
    }
}

/** Address, model and key of the transcription API, with the sentence that says where the audio goes. */
@Composable
internal fun ColumnScope.ApiFields(settings: Settings) {
    var address by remember { mutableStateOf(settings.apiBaseURL) }
    var model by remember { mutableStateOf(settings.apiModel) }
    var key by remember { mutableStateOf(Graph.secrets.get(Secrets.API_KEY)) }
    FieldRow(
        label = stringResource(R.string.field_address),
        value = address,
        onValueChange = { value ->
            address = value
            Graph.settings.update { it.copy(apiBaseURL = value.trim()) }
        },
        placeholder = "https://api.groq.com/openai/v1",
        keyboardType = KeyboardType.Uri,
    )
    RowDivider()
    FieldRow(
        label = stringResource(R.string.field_model),
        value = model,
        onValueChange = { value ->
            model = value
            Graph.settings.update { it.copy(apiModel = value.trim()) }
        },
        placeholder = "whisper-large-v3-turbo",
    )
    RowDivider()
    FieldRow(
        label = stringResource(R.string.field_key),
        value = key,
        onValueChange = { value ->
            key = value
            Graph.secrets.set(Secrets.API_KEY, value.trim())
            apiKeyEdits += 1
        },
        secret = true,
    )
    if (key.isBlank() && needsKey(address)) {
        Note(stringResource(R.string.api_key_missing), error = true)
    }
    RowDivider()
    Note(stringResource(R.string.api_note))
}

/**
 * The system's accessibility page, asking it to scroll to Legato and highlight it. The extras
 * are what the stock Settings app understands; other makers' pages ignore them.
 */
private fun accessibilitySettingsIntent(context: Context): Intent {
    val service = ComponentName(context, LegatoAccessibilityService::class.java).flattenToString()
    return LegatoAccessibilityService.settingsIntent()
        .putExtra(":settings:fragment_args_key", service)
        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", service) })
}
