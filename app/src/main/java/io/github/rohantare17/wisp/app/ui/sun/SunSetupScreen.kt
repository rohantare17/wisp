package io.github.rohantare17.wisp.app.ui.sun

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rohantare17.wisp.app.sun.Facing
import io.github.rohantare17.wisp.app.sun.Load

@Composable
fun SunSetupRouteScreen(done: () -> Unit, vm: SunSetupViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.saved) { if (s.saved) done() }
    SunSetupContent(s, vm)
}

/** One-minute setup with nothing personal: a town, which way the panels face, what you can shift. */
@Composable
fun SunSetupContent(s: SunSetupUiState, vm: SunSetupActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("screen_SunSetup"),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Use your sun first", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Where is your home?", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(s.query, vm::setQuery, Modifier.fillMaxWidth().testTag("sun_place"), singleLine = true,
                placeholder = { Text("Eindhoven or 5611") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.search() }),
                trailingIcon = { TextButton(onClick = vm::search, enabled = !s.searching) { Text(if (s.searching) "…" else "Find") } })
            Text(s.error ?: s.found?.let { "Found: ${it.first}" } ?: "A town or the 4 digits of your postcode is enough.",
                style = MaterialTheme.typography.bodySmall,
                color = if (s.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Which way do your panels face?", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Facing.entries.forEach { f -> FilterChip(s.facing == f, { vm.setFacing(f) }, { Text(f.label) }) }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("What can you shift to sunny hours?", style = MaterialTheme.typography.titleSmall)
            Load.entries.forEach { l -> LoadChoice(l, s, vm) }
            Text("Wisp opens the app you already use for it. It never controls your devices.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary)
            Text("No account, no personal data. Only the weather for your area is checked, and your place is kept to about 1 km.",
                style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = vm::save, enabled = s.canSave, modifier = Modifier.fillMaxWidth().testTag("sun_save")) { Text("Show my best hours") }
    }
    if (s.picking != null) AppPicker(s, vm)
}

@Composable
private fun LoadChoice(l: Load, s: SunSetupUiState, vm: SunSetupActions) {
    val on = l in s.loads
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (l == Load.CAR) "Electric car (biggest saving)" else l.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Switch(on, { vm.toggleLoad(l) }, Modifier.testTag("sun_load_${l.name}"))
            }
            if (on) Text(s.apps[l]?.let { "Opens ${it.label} · change" } ?: "Pick the app you use for it (optional)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable { vm.pickAppFor(l) }.padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun AppPicker(s: SunSetupUiState, vm: SunSetupActions) {
    AlertDialog(
        onDismissRequest = { vm.pickAppFor(null) },
        title = { Text("App for ${s.picking?.label?.lowercase()}") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(s.phoneApps, key = { it.packageName }) { app ->
                    Text(app.label, Modifier.fillMaxWidth().clickable { vm.chooseApp(app) }.padding(vertical = 12.dp))
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.chooseApp(null) }) { Text("No app") } },
        dismissButton = { TextButton(onClick = { vm.pickAppFor(null) }) { Text("Cancel") } },
    )
}
