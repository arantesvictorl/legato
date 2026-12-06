package dev.legato.android.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dev.legato.android.Graph
import dev.legato.android.R
import dev.legato.android.ui.components.LegatoIcon
import dev.legato.android.ui.components.LegatoIconView
import dev.legato.android.ui.theme.LegatoWordmarkStyle
import dev.legato.android.ui.theme.SlurMark
import dev.legato.android.ui.theme.cobaltAdaptive

private const val TAB_GENERAL = 0
private const val TAB_VOCABULARY = 1
private const val TAB_HISTORY = 2
private const val TAB_ABOUT = 3

private class Tab(val title: Int, val icon: LegatoIcon)

private val tabs = listOf(
    Tab(R.string.tab_general, LegatoIcon.SLIDERS),
    Tab(R.string.tab_vocabulary, LegatoIcon.BOOK),
    Tab(R.string.tab_history, LegatoIcon.CLOCK),
    Tab(R.string.tab_about, LegatoIcon.INFO),
)

/**
 * The whole app: the first-run checklist until it is dismissed, then the four tabs.
 * [updateRequests] goes up when an update notice was tapped, which opens the About tab.
 */
@Composable
fun LegatoRoot(updateRequests: Int) {
    val settings by Graph.settings.flow.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(TAB_GENERAL) }
    LaunchedEffect(updateRequests) {
        if (updateRequests > 0) tab = TAB_ABOUT
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Someone who tapped an update notice wants the update, not the checklist.
        if (!settings.onboarded && updateRequests == 0) {
            OnboardingScreen(
                settings = settings,
                onDone = { Graph.settings.update { it.copy(onboarded = true) } },
            )
        } else {
            Tabs(tab = tab, onTab = { tab = it })
        }
    }
}

@Composable
private fun Tabs(tab: Int, onTab: (Int) -> Unit) {
    val settings by Graph.settings.flow.collectAsState()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { Header(stringResource(tabs[tab].title)) },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { index, item ->
                        NavigationBarItem(
                            selected = tab == index,
                            onClick = { onTab(index) },
                            icon = {
                                LegatoIconView(item.icon, tint = LocalContentColor.current, modifier = Modifier.size(22.dp))
                            },
                            label = { Text(stringResource(item.title), maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = cobaltAdaptive(),
                                selectedTextColor = cobaltAdaptive(),
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { inner ->
        // The bars are already accounted for, so the keyboard only adds what is left of its height.
        Box(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner).imePadding()) {
            when (tab) {
                TAB_GENERAL -> GeneralScreen(settings)
                TAB_VOCABULARY -> VocabularyScreen(settings)
                TAB_HISTORY -> HistoryScreen()
                else -> AboutScreen(settings)
            }
        }
    }
}

/** The mark and wordmark, as in the Mac sidebar, over the page title. */
@Composable
private fun Header(title: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
    ) {
        Wordmark()
        Spacer(Modifier.size(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The slur mark beside "legato" in serif italic. Read aloud as the app's name. */
@Composable
internal fun Wordmark(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = "Legato" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SlurMark(Modifier.size(28.dp), cobaltAdaptive())
        Spacer(Modifier.width(7.dp))
        Text("legato", style = LegatoWordmarkStyle, color = MaterialTheme.colorScheme.onSurface)
    }
}
