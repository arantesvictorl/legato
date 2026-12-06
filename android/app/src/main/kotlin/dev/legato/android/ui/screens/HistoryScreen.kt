package dev.legato.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.ui.components.IconAction
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.LegatoIcon
import dev.legato.android.ui.components.LegatoIconView
import dev.legato.android.ui.theme.cobaltAdaptive
import dev.legato.core.HistoryEntry
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What was dictated, newest first, each with its audio to hear or transcribe again. */
@Composable
fun HistoryScreen() {
    val entries by Graph.history.entries.collectAsState()
    val inFlight by Graph.dictation.inFlight.collectAsState()
    val playing by Graph.player.playing.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        if (entries.isEmpty()) {
            Empty(Modifier.weight(1f).fillMaxWidth())
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = entries, key = { it.id }) { entry ->
                    EntryCard(entry = entry, pending = entry.id in inFlight, playing = playing == entry.id)
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                context.resources.getQuantityString(R.plurals.history_count, entries.size, entries.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            LegatoButton(
                stringResource(R.string.history_clear),
                onClick = { confirmClear = true },
                enabled = entries.isNotEmpty(),
                destructive = true,
            )
        }
    }
    if (confirmClear) {
        Confirm(
            title = stringResource(R.string.history_clear_title),
            text = stringResource(R.string.history_clear_text),
            confirm = stringResource(R.string.history_clear),
            onConfirm = {
                Graph.player.stop()
                Graph.history.clear()
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun Empty(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            LegatoIconView(
                LegatoIcon.WAVEFORM,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.history_empty),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.history_empty_detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun EntryCard(entry: HistoryEntry, pending: Boolean, playing: Boolean) {
    val context = LocalContext.current
    val failed = entry.status == HistoryEntry.Status.FAILED
    // Re-checked when the entry changes: the audio goes away with pruning, not on its own.
    val hasAudio = remember(entry) { Graph.history.hasAudio(entry.id) }
    val moment = remember(entry.date) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.date))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 2.dp),
    ) {
        Column(Modifier.padding(end = 10.dp)) {
            when {
                pending -> Text(
                    stringResource(R.string.history_transcribing),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LegatoIconView(
                        LegatoIcon.WARNING,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        entry.error ?: stringResource(R.string.history_failed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                else -> Text(
                    entry.text.trim(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.history_meta, moment, entry.duration.roundToInt(), entry.engine),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (!failed && !pending) {
                IconAction(LegatoIcon.COPY, stringResource(R.string.history_copy), onClick = { copy(context, entry.text) })
            }
            if (hasAudio && !pending) {
                if (playing) {
                    IconAction(
                        LegatoIcon.STOP, stringResource(R.string.history_stop),
                        onClick = { Graph.player.stop() }, tint = cobaltAdaptive(),
                    )
                } else {
                    IconAction(LegatoIcon.PLAY, stringResource(R.string.history_play), onClick = { play(entry.id) })
                }
                IconAction(
                    LegatoIcon.RETRY, stringResource(R.string.history_again),
                    onClick = { Graph.dictation.retranscribe(entry.id) },
                )
            }
            IconAction(
                LegatoIcon.TRASH, stringResource(R.string.action_delete),
                onClick = {
                    if (playing) Graph.player.stop()
                    Graph.history.delete(entry.id)
                },
            )
        }
    }
}

/** Reads the audio off the main thread, then plays it. */
private fun play(id: String) {
    Graph.appScope.launch(Dispatchers.IO) {
        Graph.history.loadAudio(id)?.let { Graph.player.play(id, it) }
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.dictation_clip_label), text.trim()))
    // Android 13 and later show their own confirmation when something is copied.
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.dictation_copied, Toast.LENGTH_SHORT).show()
    }
}
