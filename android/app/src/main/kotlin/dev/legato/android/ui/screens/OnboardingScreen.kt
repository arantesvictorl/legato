package dev.legato.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.legato.android.R
import dev.legato.android.ui.components.LegatoButton
import dev.legato.android.ui.components.Section
import dev.legato.core.Settings

/** First run: what Legato needs before it can dictate, one row each, and a way through. */
@Composable
fun OnboardingScreen(settings: Settings, onDone: () -> Unit) {
    val complete = setupComplete(settings)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Wordmark()
            Spacer(Modifier.height(18.dp))
            Text(
                stringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.onboarding_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Section(footer = stringResource(R.string.onboarding_footer)) {
            SetupSteps(settings, full = true)
        }
        LegatoButton(
            text = stringResource(if (complete) R.string.onboarding_done else R.string.onboarding_later),
            onClick = onDone,
            modifier = Modifier.fillMaxWidth(),
            prominent = complete,
        )
    }
}
