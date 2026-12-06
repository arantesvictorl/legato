package dev.legato.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.data.Secrets
import dev.legato.android.engine.ModelState
import dev.legato.android.engine.sizeLabel
import dev.legato.android.engine.title
import dev.legato.android.ui.components.FieldRow
import dev.legato.android.ui.components.IconAction
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.LegatoField
import dev.legato.android.ui.components.LegatoIcon
import dev.legato.android.ui.components.Note
import dev.legato.android.ui.components.PickerRow
import dev.legato.android.ui.components.ProgressLine
import dev.legato.android.ui.components.RowDivider
import dev.legato.android.ui.components.Section
import dev.legato.android.ui.components.SegmentedRow
import dev.legato.android.ui.components.SwitchRow
import dev.legato.android.ui.pill.BubbleIdle
import dev.legato.android.ui.theme.cobaltAdaptive
import dev.legato.core.EngineKind
import dev.legato.core.LocalModel
import dev.legato.core.Settings

/** The Mac's General and Transcription tabs in one scroll: the bubble, the engine, cleanup, behaviour. */
@Composable
fun GeneralScreen(settings: Settings) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        BubbleSection(settings)
        TryIt()
        Section(title = stringResource(R.string.general_setup)) { SetupSteps(settings, full = false) }
        TranscriptionSection(settings)
        CleanupSection(settings)
        BehaviourSection(settings)
    }
}

@Composable
private fun BubbleSection(settings: Settings) {
    Section {
        SwitchRow(
            title = stringResource(R.string.general_bubble),
            checked = settings.bubbleEnabled,
            onCheckedChange = { on -> Graph.settings.update { it.copy(bubbleEnabled = on) } },
        )
        RowDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BubbleIdle(size = 40.dp)
            Spacer(Modifier.width(14.dp))
            Text(
                stringResource(R.string.general_bubble_detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** A text field right here, so opening the keyboard shows the bubble without leaving the app. */
@Composable
private fun TryIt() {
    var text by rememberSaveable { mutableStateOf("") }
    Section(title = stringResource(R.string.general_try)) {
        LegatoField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            placeholder = stringResource(R.string.general_try_placeholder),
            singleLine = false,
            minLines = 3,
            capitalization = KeyboardCapitalization.Sentences,
        )
    }
}

@Composable
private fun TranscriptionSection(settings: Settings) {
    Section(title = stringResource(R.string.general_transcription)) {
        SegmentedRow(
            options = listOf(
                EngineKind.LOCAL to stringResource(R.string.engine_on_phone),
                EngineKind.API to stringResource(R.string.engine_with_api),
            ),
            selected = settings.engine,
            onSelect = { kind -> Graph.settings.update { it.copy(engine = kind) } },
        )
        RowDivider()
        if (settings.engine == EngineKind.LOCAL) {
            val states by Graph.models.state.collectAsState()
            LocalModel.entries.forEach { model ->
                ModelRow(
                    model = model,
                    state = states[model] ?: ModelState.NotDownloaded,
                    selected = settings.localModel == model,
                )
                RowDivider()
            }
            PickerRow(
                title = stringResource(R.string.general_keep_in_memory),
                options = listOf(
                    5 to stringResource(R.string.keep_5_minutes),
                    15 to stringResource(R.string.keep_15_minutes),
                    60 to stringResource(R.string.keep_1_hour),
                    0 to stringResource(R.string.keep_always),
                ),
                selected = settings.unloadAfterMinutes,
                onSelect = { minutes -> Graph.settings.update { it.copy(unloadAfterMinutes = minutes) } },
            )
            RowDivider()
            Note(stringResource(R.string.general_keep_note))
        } else {
            ApiFields(settings)
        }
        RowDivider()
        PickerRow(
            title = stringResource(R.string.general_language),
            options = listOf(
                "pt" to "Português",
                "en" to "English",
                "es" to "Español",
                "auto" to stringResource(R.string.language_detect),
            ),
            selected = settings.language,
            onSelect = { code -> Graph.settings.update { it.copy(language = code) } },
        )
    }
}

/** One local model: tap to use it, with its place on disk and the button that changes that. */
@Composable
private fun ModelRow(model: LocalModel, state: ModelState, selected: Boolean) {
    var confirmDelete by remember { mutableStateOf(false) }
    val accent = cobaltAdaptive()
    val idle = MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = { Graph.settings.update { it.copy(localModel = model) } },
            )
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val width = 1.6.dp.toPx()
            drawCircle(if (selected) accent else idle, radius = (size.minDimension - width) / 2f, style = Stroke(width))
            if (selected) drawCircle(accent, radius = size.minDimension * 0.27f)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(model.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = when (state) {
                    is ModelState.NotDownloaded -> stringResource(R.string.model_not_downloaded, model.sizeLabel)
                    is ModelState.Downloading -> stringResource(R.string.model_downloading, (state.progress * 100).toInt())
                    is ModelState.Ready -> stringResource(R.string.model_downloaded, model.sizeLabel)
                    is ModelState.Failed -> state.message
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state is ModelState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state is ModelState.Downloading) {
                Spacer(Modifier.height(8.dp))
                ProgressLine(state.progress)
            }
        }
        Spacer(Modifier.width(10.dp))
        when (state) {
            is ModelState.NotDownloaded ->
                LegatoButton(stringResource(R.string.action_download), onClick = { Graph.models.download(model) })
            is ModelState.Failed ->
                LegatoButton(stringResource(R.string.action_try_again), onClick = { Graph.models.download(model) })
            is ModelState.Downloading ->
                LegatoButton(stringResource(R.string.action_cancel), onClick = { Graph.models.cancel(model) })
            is ModelState.Ready ->
                IconAction(LegatoIcon.TRASH, stringResource(R.string.action_delete), onClick = { confirmDelete = true })
        }
    }
    if (confirmDelete) {
        Confirm(
            title = stringResource(R.string.model_delete_title, model.title),
            text = stringResource(R.string.model_delete_text, model.sizeLabel),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                Graph.localEngine.unload()
                Graph.models.delete(model)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Asks before something that cannot be undone. */
@Composable
internal fun Confirm(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirm, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    )
}

@Composable
private fun CleanupSection(settings: Settings) {
    Section(title = stringResource(R.string.general_cleanup)) {
        SwitchRow(
            title = stringResource(R.string.cleanup_enable),
            checked = settings.cleanupEnabled,
            onCheckedChange = { on -> Graph.settings.update { it.copy(cleanupEnabled = on) } },
        )
        if (settings.cleanupEnabled) {
            RowDivider()
            CleanupFields(settings)
        }
        RowDivider()
        Note(stringResource(R.string.cleanup_note))
    }
}

@Composable
private fun ColumnScope.CleanupFields(settings: Settings) {
    var address by remember { mutableStateOf(settings.cleanupBaseURL) }
    var model by remember { mutableStateOf(settings.cleanupModel) }
    var key by remember { mutableStateOf(Graph.secrets.get(Secrets.CLEANUP_KEY)) }
    var prompt by remember { mutableStateOf(settings.cleanupPrompt) }
    FieldRow(
        label = stringResource(R.string.field_address),
        value = address,
        onValueChange = { value ->
            address = value
            Graph.settings.update { it.copy(cleanupBaseURL = value.trim()) }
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
            Graph.settings.update { it.copy(cleanupModel = value.trim()) }
        },
        placeholder = Settings.DEFAULT_CLEANUP_MODEL,
    )
    RowDivider()
    FieldRow(
        label = stringResource(R.string.field_key),
        value = key,
        onValueChange = { value ->
            key = value
            Graph.secrets.set(Secrets.CLEANUP_KEY, value.trim())
        },
        secret = true,
    )
    // Without the key the service refuses, and the text is typed as dictated with no sign why.
    if (key.isBlank() && needsKey(address)) {
        Note(stringResource(R.string.cleanup_key_missing), error = true)
    }
    RowDivider()
    FieldRow(
        label = stringResource(R.string.cleanup_instructions),
        value = prompt,
        onValueChange = { value ->
            prompt = value
            Graph.settings.update { it.copy(cleanupPrompt = value) }
        },
        singleLine = false,
        minLines = 3,
    )
    if (prompt != Settings.DEFAULT_CLEANUP_PROMPT) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                prompt = Settings.DEFAULT_CLEANUP_PROMPT
                Graph.settings.update { it.copy(cleanupPrompt = Settings.DEFAULT_CLEANUP_PROMPT) }
            }) { Text(stringResource(R.string.cleanup_reset)) }
        }
    }
    RowDivider()
    PickerRow(
        title = stringResource(R.string.cleanup_use_in),
        options = listOf(
            true to stringResource(R.string.cleanup_every_app),
            false to stringResource(R.string.cleanup_only_these),
        ),
        selected = settings.cleanupEverywhere,
        onSelect = { everywhere -> Graph.settings.update { it.copy(cleanupEverywhere = everywhere) } },
    )
    if (!settings.cleanupEverywhere) CleanupApps(settings)
}

/** The apps cleanup runs in, by package name: Android does not let an app list the others freely. */
@Composable
private fun ColumnScope.CleanupApps(settings: Settings) {
    var name by rememberSaveable { mutableStateOf("") }
    val add = {
        val value = name.trim()
        if (value.isNotEmpty()) {
            Graph.settings.update { if (value in it.cleanupApps) it else it.copy(cleanupApps = it.cleanupApps + value) }
            name = ""
        }
    }
    settings.cleanupApps.forEach { app ->
        RowDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                app,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconAction(
                LegatoIcon.MINUS_CIRCLE,
                label = stringResource(R.string.action_remove),
                onClick = { Graph.settings.update { it.copy(cleanupApps = it.cleanupApps - app) } },
            )
        }
    }
    RowDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegatoField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.weight(1f),
            placeholder = stringResource(R.string.cleanup_app_placeholder),
            keyboardType = KeyboardType.Uri,
            onDone = add,
        )
        Spacer(Modifier.width(10.dp))
        LegatoButton(stringResource(R.string.cleanup_add_app), onClick = add, enabled = name.isNotBlank())
    }
    RowDivider()
    Note(stringResource(R.string.cleanup_apps_note))
}

@Composable
private fun BehaviourSection(settings: Settings) {
    Section(title = stringResource(R.string.general_behaviour)) {
        SwitchRow(
            title = stringResource(R.string.behaviour_trailing_space),
            checked = settings.trailingSpace,
            onCheckedChange = { on -> Graph.settings.update { it.copy(trailingSpace = on) } },
        )
        RowDivider()
        SwitchRow(
            title = stringResource(R.string.behaviour_haptics),
            checked = settings.haptics,
            onCheckedChange = { on -> Graph.settings.update { it.copy(haptics = on) } },
        )
        RowDivider()
        PickerRow(
            title = stringResource(R.string.behaviour_history),
            options = listOf(
                20 to stringResource(R.string.history_last_20),
                100 to stringResource(R.string.history_last_100),
                1000 to stringResource(R.string.history_last_1000),
            ),
            selected = settings.historyLimit,
            onSelect = { limit -> Graph.settings.update { it.copy(historyLimit = limit) } },
        )
    }
}
