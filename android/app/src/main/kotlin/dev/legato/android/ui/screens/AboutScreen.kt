package dev.legato.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.legato.android.BuildConfig
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.LegatoIcon
import dev.legato.android.ui.components.LegatoIconView
import dev.legato.android.ui.components.LocalResumeTick
import dev.legato.android.ui.components.ProgressLine
import dev.legato.android.ui.components.RowDivider
import dev.legato.android.ui.components.Section
import dev.legato.android.ui.components.SettingRow
import dev.legato.android.ui.components.Spinner
import dev.legato.android.ui.components.SwitchRow
import dev.legato.android.ui.theme.LegatoWordmarkStyle
import dev.legato.android.ui.theme.SlurMark
import dev.legato.android.ui.theme.cobaltAdaptive
import dev.legato.android.update.UpdateState
import dev.legato.android.update.Updater
import dev.legato.core.Settings

/** What this is, which version, and the way to the next one. */
@Composable
fun AboutScreen(settings: Settings) {
    val context = LocalContext.current
    val updater = Graph.updater
    val state by updater.state.collectAsState()
    // Coming back from the "install unknown apps" page, the updater carries on by itself.
    // It also notices here an install that Android dropped while the app was away.
    val tick = LocalResumeTick.current
    LaunchedEffect(tick) { updater.resume() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SlurMark(Modifier.size(72.dp), cobaltAdaptive())
            Spacer(Modifier.height(6.dp))
            Text("legato", style = LegatoWordmarkStyle, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.about_name),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(R.string.update_version, updater.installedVersion),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section(title = stringResource(R.string.update_title)) {
            UpdateStatus(state, updater)
            RowDivider()
            SwitchRow(
                title = stringResource(R.string.update_auto_check),
                checked = settings.autoUpdateCheck,
                onCheckedChange = { on -> Graph.settings.update { it.copy(autoUpdateCheck = on) } },
            )
        }

        Section(footer = stringResource(R.string.about_privacy)) {
            val address = "https://github.com/" + BuildConfig.UPDATE_REPO
            SettingRow(
                title = stringResource(R.string.about_source),
                detail = "github.com/" + BuildConfig.UPDATE_REPO,
                modifier = Modifier.clickable(role = Role.Button) {
                    context.openActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
                },
                trailing = {
                    LegatoIconView(
                        LegatoIcon.ARROW,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

/** The updater's state as one block: what is going on, and the one thing to do about it. */
@Composable
private fun ColumnScope.UpdateStatus(state: UpdateState, updater: Updater) {
    val context = LocalContext.current
    when (state) {
        is UpdateState.Idle -> StatusLine(
            text = stringResource(R.string.about_update_idle),
            button = stringResource(R.string.update_check),
            onClick = { updater.check(force = true) },
        )
        is UpdateState.Checking -> StatusLine(text = stringResource(R.string.update_checking), busy = true)
        is UpdateState.UpToDate -> StatusLine(
            text = stringResource(R.string.update_up_to_date),
            button = stringResource(R.string.update_check),
            onClick = { updater.check(force = true) },
        )
        is UpdateState.Available -> {
            StatusLine(
                text = stringResource(R.string.update_available, state.info.version),
                button = stringResource(R.string.update_install),
                prominent = true,
                onClick = { updater.downloadAndInstall(state.info) },
            )
            val notes = state.info.notes.trim()
            if (notes.isNotEmpty()) {
                RowDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(R.string.update_notes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        is UpdateState.Downloading -> {
            StatusLine(
                text = stringResource(R.string.update_downloading, (state.progress * 100).toInt()),
                button = stringResource(R.string.update_cancel),
                onClick = { updater.cancel() },
            )
            ProgressLine(state.progress, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
        }
        is UpdateState.Verifying -> StatusLine(text = stringResource(R.string.update_verifying), busy = true)
        // Android may take its time, or never answer. Cancel is the way out of both.
        is UpdateState.Installing -> StatusLine(
            text = stringResource(R.string.update_installing),
            button = stringResource(R.string.update_cancel),
            busy = true,
            onClick = { updater.cancel() },
        )
        is UpdateState.Confirming -> StatusLine(
            text = stringResource(R.string.update_confirming),
            button = stringResource(R.string.update_continue),
            prominent = true,
            onClick = { updater.confirm() },
            secondary = stringResource(R.string.update_cancel),
            onSecondary = { updater.cancel() },
        )
        is UpdateState.NeedsPermission -> StatusLine(
            text = stringResource(R.string.update_needs_permission),
            button = stringResource(R.string.update_allow),
            prominent = true,
            onClick = { context.openActivity(updater.permissionIntent()) },
        )
        is UpdateState.Failed -> {
            // Always from a fresh look at the releases: the one that failed may have been
            // replaced by a newer one, and its file deleted.
            StatusLine(
                text = state.message,
                button = stringResource(R.string.update_retry),
                error = true,
                onClick = { updater.check(force = true) },
            )
        }
    }
}

@Composable
private fun StatusLine(
    text: String,
    button: String? = null,
    busy: Boolean = false,
    prominent: Boolean = false,
    error: Boolean = false,
    onClick: () -> Unit = {},
    secondary: String? = null,
    onSecondary: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            Spinner()
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (secondary != null) {
            Spacer(Modifier.width(12.dp))
            LegatoButton(secondary, onClick = onSecondary)
        }
        if (button != null) {
            Spacer(Modifier.width(if (secondary != null) 8.dp else 12.dp))
            LegatoButton(button, onClick = onClick, prominent = prominent)
        }
    }
}
