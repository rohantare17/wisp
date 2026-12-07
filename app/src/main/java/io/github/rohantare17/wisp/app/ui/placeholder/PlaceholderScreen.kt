package io.github.rohantare17.wisp.app.ui.placeholder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A screen not rebuilt yet (docs/REVAMP.md): says which phase brings it, and opens the current app meanwhile. */
@Composable
fun PlaceholderScreen(title: String, what: String, phase: Int, openOldApp: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag("screen_$title"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(what, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Being rebuilt in Compose (phase $phase of the revamp). Use the current app for this meanwhile.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = openOldApp) { Text("Open the current app") }
    }
}
