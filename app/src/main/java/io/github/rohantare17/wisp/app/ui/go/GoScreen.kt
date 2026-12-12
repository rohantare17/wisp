package io.github.rohantare17.wisp.app.ui.go

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rohantare17.wisp.GoView
import io.github.rohantare17.wisp.GoViewSwitch
import io.github.rohantare17.wisp.Notifier
import io.github.rohantare17.wisp.ParkOptions
import io.github.rohantare17.wisp.ParkRow
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.PlaceFinder
import io.github.rohantare17.wisp.app.ui.theme.LocalPalette
import java.util.Calendar

/** What the Go screen can ask for. The ViewModel implements it; tests pass a recorder. */
interface GoActions {
    fun query(q: String)
    fun search()
    fun choose(c: PlaceFinder.Candidate)
    fun dismissChoices()
    fun hours(h: Double)
    fun start(millis: Long?)
    fun battery(pct: Int)
    fun balance(v: Float)
    fun freeOnly(v: Boolean)
}

/** Go with its ViewModel (the app). */
@Composable
fun GoRouteScreen(vm: GoViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = remember(vm) {
        object : GoActions {
            override fun query(q: String) = vm.setQuery(q)
            override fun search() = vm.search()
            override fun choose(c: PlaceFinder.Candidate) = vm.go(Place(c.label, c.lat, c.lon, c.kind))
            override fun dismissChoices() = vm.dismissChoices()
            override fun hours(h: Double) = vm.setHours(h)
            override fun start(millis: Long?) = vm.setStart(millis)
            override fun battery(pct: Int) = vm.setBattery(pct)
            override fun balance(v: Float) = vm.setBalance(v)
            override fun freeOnly(v: Boolean) = vm.setFreeOnly(v)
        }
    }
    GoContent(state, actions)
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning ☀️ Where are we going today?"
    in 12..17 -> "Good afternoon 🚗 Where to next?"
    in 18..22 -> "Good evening 🌙 Off somewhere nice?"
    else -> "Night owl 🦉 Let's find you a good spot."
}

/** Go, stateless: draws [state], reports taps to [actions]. */
@Composable
fun GoContent(state: GoUiState, actions: GoActions) {
    val focus = LocalFocusManager.current
    var dialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showAll by rememberSaveable(state.center) { mutableStateOf(false) }
    val ctx = LocalContext.current
    var isNew by rememberSaveable { mutableStateOf(GoView.isNew(ctx)) }

    LazyColumn(
        modifier = Modifier.fillMaxWidth().testTag("screen_Go"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(greeting(), style = MaterialTheme.typography.titleMedium)
                Text("Arrive smart!", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        item {
            OutlinedTextField(
                value = state.query, onValueChange = actions::query,
                modifier = Modifier.fillMaxWidth().testTag("go_query"),
                placeholder = { Text("Where are you going? e.g. Five Guys Eindhoven 18:00") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); actions.search() }),
                trailingIcon = {
                    IconButton(onClick = { focus.clearFocus(); actions.search() }, modifier = Modifier.testTag("go_search")) {
                        Icon(Icons.Filled.Search, contentDescription = "Search")
                    }
                },
            )
        }
        item { Chips(state, actions) }
        if (state.steps.isNotEmpty() && state.busy) item { Checklist(state.steps) }
        state.status?.let { s -> item { Text(s, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("go_status")) } }
        items(state.warnings) { w -> Text(w, color = Color(0xFFFFC857), style = MaterialTheme.typography.bodySmall) }
        val center = state.center
        if (center != null && (state.picks.isNotEmpty() || state.others.isNotEmpty()))
            item { GoViewSwitch(isNew) { isNew = it; GoView.setNew(ctx, it) } }
        if (isNew && center != null && state.others.isNotEmpty()) item {
            LadderView(center, state.others, hoursLabel(state.hours), state.balance, onDetails = { r -> dialog = r.name to r.dialog })
        } else {
        state.best?.let { b -> item { BestPlanCard(b) { dialog = "Why this plan" to b.details } } }
        items(state.picks) { p ->
            OptionCard(p.row, badge = p.labels.joinToString(" · "), extra = p.trade, highlight = p.isBest && state.best == null) { dialog = p.row.name to p.row.dialog }
        }
        if (state.picks.isNotEmpty()) item {
            Column {
                Text(if (state.balance <= 10f) "Only the price counts" else if (state.balance >= 90f) "Least walking" else "Cheapest ↔ Closest",
                    style = MaterialTheme.typography.labelLarge)
                Slider(value = state.balance, onValueChange = actions::balance, valueRange = 0f..100f, modifier = Modifier.testTag("go_balance"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Free spots only", modifier = Modifier.weight(1f))
                    Switch(checked = state.freeOnly, onCheckedChange = actions::freeOnly, modifier = Modifier.testTag("go_free_only"))
                }
            }
        }
        if (state.others.isNotEmpty()) {
            item { Text("Other options", style = MaterialTheme.typography.titleSmall) }
            items(state.others.take(if (showAll) 60 else 2)) { r ->
                OptionCard(r, badge = r.live, extra = null, highlight = false) { dialog = r.name to r.dialog }
            }
            if (!showAll && state.others.size > 2) item {
                TextButton(onClick = { showAll = true }, modifier = Modifier.testTag("go_show_all")) { Text("Show all ${state.others.size} options ▾") }
            }
        }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    state.choices?.let { choices ->
        AlertDialog(
            onDismissRequest = actions::dismissChoices,
            title = { Text(if (choices.isEmpty()) "Not on the open map" else "Which one?") },
            text = {
                Column {
                    if (choices.isEmpty()) Text("Try a street address, or add the city name.")
                    choices.forEach { c ->
                        Text(c.label.split(", ").take(3).joinToString(", "),
                            modifier = Modifier.fillMaxWidth().clickable { actions.choose(c) }.padding(vertical = 10.dp).testTag("choice"))
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions::dismissChoices) { Text("Cancel") } },
        )
    }
    dialog?.let { (title, body) ->
        AlertDialog(onDismissRequest = { dialog = null }, title = { Text(title) }, text = { Text(body) },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } })
    }
}

@Composable
private fun Chips(state: GoUiState, actions: GoActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Menu("🕒 " + GoViewModel.whenText(state.start).replaceFirstChar { it.uppercase() }, "go_when",
            listOf("Now" to { actions.start(null) }, "In 1 hour" to { actions.start(System.currentTimeMillis() + 3_600_000L) },
                "Tonight 19:00" to { actions.start(at(0, 19)) }, "Tomorrow 10:00" to { actions.start(at(1, 10)) }))
        Menu("⏱ " + hoursLabel(state.hours), "go_hours", listOf(1.0, 2.0, 4.0, 10.0).map { h -> hoursLabel(h) to { actions.hours(h) } })
        Menu("🔋 ${state.battery}%", "go_battery", (10..90 step 10).map { p -> "$p%" to { actions.battery(p) } })
    }
}

private fun at(daysAhead: Int, hour: Int) = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, daysAhead); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
    if (daysAhead == 0 && timeInMillis < System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
}.timeInMillis

fun hoursLabel(h: Double) = if (h >= 10) "All day" else "${h.toInt()} h"

@Composable
private fun Menu(label: String, tag: String, items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Column {
        AssistChip(onClick = { open = true }, label = { Text(label) }, modifier = Modifier.testTag(tag))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (l, f) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; f() }) }
        }
    }
}

/** What we're checking, step by step: the active step pulses, done steps get ✓ and what was found, problems ⚠. */
@Composable
fun Checklist(steps: List<CheckStep>) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(1f, 0.35f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "alpha")
    val done = steps.count { it.state == StepState.DONE || it.state == StepState.WARN }
    val accent = Color(LocalPalette.current.accent)
    Card(modifier = Modifier.fillMaxWidth().testTag("go_checklist").animateContentSize()) {
        Column(Modifier.padding(12.dp)) {
            LinearProgressIndicator(progress = { 0.04f + 0.96f * done / steps.size }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            steps.forEach { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).alpha(if (s.state == StepState.ACTIVE) a else 1f),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(when (s.state) { StepState.DONE -> "✓"; StepState.WARN -> "⚠"; else -> s.icon },
                        color = when (s.state) { StepState.DONE -> accent; StepState.WARN -> Color(0xFFFFC857); else -> Color.Unspecified },
                        modifier = Modifier.width(30.dp))
                    Text(s.label, modifier = Modifier.weight(1f),
                        color = if (s.state == StepState.WAITING) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurface)
                    Text(s.note, style = MaterialTheme.typography.bodySmall,
                        color = if (s.state == StepState.WARN) Color(0xFFFFC857) else accent)
                }
            }
        }
    }
}

@Composable
private fun BestPlanCard(b: ParkOptions.BestPlan, onDetails: () -> Unit) {
    val ctx = LocalContext.current
    val accent = Color(LocalPalette.current.accent)
    Card(modifier = Modifier.fillMaxWidth().testTag("go_best"),
        colors = CardDefaults.cardColors(containerColor = accent, contentColor = Color(0xFF0E1E14))) {
        Column(Modifier.padding(16.dp)) {
            Text(b.label, style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(b.price, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            b.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
            Text(b.sourceLine, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp).alpha(0.75f))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    try { ctx.startActivity(Notifier.navigateIntent(b.navLat, b.navLon, b.navName)) }
                    catch (_: ActivityNotFoundException) { Toast.makeText(ctx, "No maps app found", Toast.LENGTH_LONG).show() }
                }) { Text("Navigate") }
                TextButton(onClick = onDetails) { Text("Details", color = Color(0xFF0E1E14)) }
            }
        }
    }
}

@Composable
private fun OptionCard(r: ParkRow, badge: String?, extra: String?, highlight: Boolean, onClick: () -> Unit) {
    val accent = Color(LocalPalette.current.accent)
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("option"),
        colors = if (highlight) CardDefaults.cardColors(containerColor = accent, contentColor = Color(0xFF0E1E14)) else CardDefaults.cardColors()) {
        Column(Modifier.padding(14.dp)) {
            AnimatedVisibility(badge != null) { Text(badge.orEmpty(), style = MaterialTheme.typography.labelMedium, color = if (highlight) Color.Unspecified else accent) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(r.pill ?: r.priceText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Text(listOfNotNull(ParkOptions.walkText(r), r.live.takeIf { badge != r.live }, extra).joinToString(" · ") +
                "\n" + r.confidence, style = MaterialTheme.typography.bodySmall)
        }
    }
}
