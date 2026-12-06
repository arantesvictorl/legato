package dev.legato.android.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.a11y.LegatoAccessibilityService
import dev.legato.android.data.Secrets
import dev.legato.android.engine.ModelState
import dev.legato.android.engine.sizeLabel
import dev.legato.android.engine.title
import dev.legato.android.ui.components.FieldRow
import dev.legato.android.ui.components.LocalResumeTick
import dev.legato.android.ui.components.Note
import dev.legato.android.ui.components.RowDivider
import dev.legato.android.ui.components.StepRow
import dev.legato.android.ui.components.SwitchRow
import dev.legato.core.EngineKind
import dev.legato.core.Settings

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
    val service = remember(tick, connected) { LegatoAccessibilityService.isEnabled(context) }
    val engine = settings.engine == EngineKind.API || models[settings.localModel] == ModelState.Ready
    return microphone && service && engine
}

/**
 * A checklist row for a runtime permission. The first tap asks; once Android stops showing
 * its dialog (the user refused), the button opens the app's settings page instead.
 */
@Composable
private fun PermissionStep(permission: String, title: String, detail: String) {
    val context = LocalContext.current
    val tick = LocalResumeTick.current
    var answers by remember { mutableIntStateOf(0) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val granted = remember(tick, answers) { isGranted(context, permission) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) refused = true
        answers += 1
    }
    StepRow(
        done = granted,
        title = title,
        detail = detail,
        button = stringResource(if (refused) R.string.action_open_settings else R.string.action_allow),
        onClick = { if (refused) context.openActivity(appInfoIntent(context)) else request.launch(permission) },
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
    StepRow(
        done = service,
        title = stringResource(R.string.step_bubble),
        detail = stringResource(R.string.step_bubble_detail),
        button = stringResource(R.string.action_open_settings),
        onClick = { context.openActivity(LegatoAccessibilityService.settingsIntent()) },
    )
    // Android 13 and later lock accessibility for apps installed from outside a store until
    // the user lifts the restriction on the app's own page.
    if (!service && Build.VERSION.SDK_INT >= 33) {
        StepRow(
            done = false,
            title = stringResource(R.string.step_restricted),
            detail = stringResource(R.string.step_restricted_detail),
            button = stringResource(R.string.action_app_info),
            onClick = { context.openActivity(appInfoIntent(context)) },
        )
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
                is ModelState.Downloading -> stringResource(R.string.model_downloading, (state.progress * 100).toInt())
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
        },
        secret = true,
    )
    RowDivider()
    Note(stringResource(R.string.api_note))
}
