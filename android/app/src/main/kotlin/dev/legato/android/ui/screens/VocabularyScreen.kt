package dev.legato.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.ui.components.IconAction
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.LegatoField
import dev.legato.android.ui.components.LegatoIcon
import dev.legato.android.ui.components.LegatoIconView
import dev.legato.android.ui.components.RowDivider
import dev.legato.android.ui.components.Section
import dev.legato.core.Replacement
import dev.legato.core.Settings

/** Words Legato should spell the user's way, and phrases it should swap for something else. */
@Composable
fun VocabularyScreen(settings: Settings) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Words(settings)
        Replacements(settings)
    }
}

@Composable
private fun Words(settings: Settings) {
    var term by rememberSaveable { mutableStateOf("") }
    val add = {
        val value = term.trim()
        if (value.isNotEmpty()) {
            Graph.settings.update { if (value in it.vocabulary) it else it.copy(vocabulary = it.vocabulary + value) }
            term = ""
        }
    }
    Section(title = stringResource(R.string.vocab_words), footer = stringResource(R.string.vocab_words_footer)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegatoField(
                value = term,
                onValueChange = { term = it },
                modifier = Modifier.weight(1f),
                placeholder = stringResource(R.string.vocab_add_word),
                onDone = add,
            )
            Spacer(Modifier.width(10.dp))
            LegatoButton(stringResource(R.string.action_add), onClick = add, enabled = term.isNotBlank())
        }
        settings.vocabulary.forEach { word ->
            RowDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    word,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconAction(
                    LegatoIcon.MINUS_CIRCLE,
                    label = stringResource(R.string.action_remove),
                    onClick = { Graph.settings.update { it.copy(vocabulary = it.vocabulary - word) } },
                )
            }
        }
    }
}

@Composable
private fun Replacements(settings: Settings) {
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    val add = {
        val key = from.trim()
        val value = to
        if (key.isNotEmpty() && value.isNotEmpty()) {
            Graph.settings.update { it.copy(replacements = it.replacements + Replacement(from = key, to = value)) }
            from = ""
            to = ""
        }
    }
    Section(
        title = stringResource(R.string.vocab_replacements),
        footer = stringResource(R.string.vocab_replacements_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption(stringResource(R.string.vocab_when_i_say))
                    LegatoField(
                        value = from,
                        onValueChange = { from = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(R.string.vocab_when_i_say_example),
                    )
                }
                Arrow()
                Column(Modifier.weight(1f)) {
                    Caption(stringResource(R.string.vocab_write))
                    LegatoField(
                        value = to,
                        onValueChange = { to = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(R.string.vocab_write_example),
                        onDone = add,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                LegatoButton(
                    stringResource(R.string.action_add),
                    onClick = add,
                    enabled = from.isNotBlank() && to.isNotEmpty(),
                )
            }
        }
        settings.replacements.forEach { rule ->
            RowDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    rule.from,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Arrow()
                Text(
                    rule.to,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconAction(
                    LegatoIcon.MINUS_CIRCLE,
                    label = stringResource(R.string.action_remove),
                    onClick = {
                        Graph.settings.update { current ->
                            current.copy(replacements = current.replacements.filterNot { it.id == rule.id })
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 3.dp),
    )
}

@Composable
private fun Arrow() {
    LegatoIconView(
        LegatoIcon.ARROW,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp).size(16.dp),
    )
}
