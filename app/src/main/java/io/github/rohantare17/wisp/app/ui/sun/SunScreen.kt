package io.github.rohantare17.wisp.app.ui.sun

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.PlannedLoad
import io.github.rohantare17.wisp.app.sun.Strength
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.sun.eur
import io.github.rohantare17.wisp.app.ui.theme.LocalPalette
import java.time.LocalDate

/** What the Energy tab can ask for. The screen only draws [SunUiState] and sends these. */
interface SunActions {
    fun select(i: Int)
    fun toggleDone(date: LocalDate, p: PlannedLoad)
    fun openApp(load: Load)
    fun openPlan()
    fun openSetup()
    fun retry()
    fun dismissMessage()
}

@Composable
fun SunRouteScreen(onPlan: () -> Unit, onSetup: () -> Unit, vm: SunViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    SunContent(s, remember(vm) {
        object : SunActions {
            override fun select(i: Int) = vm.select(i)
            override fun toggleDone(date: LocalDate, p: PlannedLoad) { vm.toggleDone(date, p) }
            override fun openApp(load: Load) = vm.openApp(load)
            override fun openPlan() = onPlan()
            override fun openSetup() = onSetup()
            override fun retry() = vm.refresh()
            override fun dismissMessage() = vm.dismissMessage()
        }
    })
}

@Composable
fun SunContent(s: SunUiState, a: SunActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("screen_Energy"),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Text("Energy" + if (s.place.isNotBlank()) " · ${s.place.substringBefore(',')}" else "",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Use your sun first", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        when {
            s.needsSetup -> SetupPrompt(a)
            s.loading && s.days.isEmpty() -> Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() }
            s.error != null && s.days.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.error); OutlinedButton(onClick = a::retry) { Text("Try again") }
            }
            else -> Days(s, a)
        }
        s.message?.let { m ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.clickable(onClick = a::dismissMessage)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = a::openSetup) { Text("Setup") }
                }
            }
        }
    }
}

@Composable
private fun SetupPrompt(a: SunActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Don't sell your sun for 2 cents", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("From 1 January 2027, power you send to the grid earns almost nothing, and you buy it back for about 30 cents. " +
                "Wisp plans when to use it yourself.", style = MaterialTheme.typography.bodyMedium)
            Text("No account, no address, no bill: just your town and the weather.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = a::openSetup, modifier = Modifier.fillMaxWidth().testTag("sun_setup")) { Text("Set up in a minute") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Days(s: SunUiState, a: SunActions) {
    val day = s.day ?: return
    val pal = LocalPalette.current
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        s.days.forEachIndexed { i, d ->
            SegmentedButton(selected = i == s.selected, onClick = { a.select(i) }, shape = SegmentedButtonDefaults.itemShape(i, s.days.size),
                modifier = Modifier.testTag("sun_day_$i")) { Text(d.label) }
        }
    }
    Hero(day, if (s.selected == 0) s.nowHour else null, Color(pal.accent3))
    if (s.tomorrowWorthIt) PlanBanner(s, a)
    val v = day.verdict
    if (v.strength == Strength.DARK) DarkDay(day.label)
    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (v.strength == Strength.STRONG) "Biggest savings first" else "Worth it ${day.label.lowercase()}",
            style = MaterialTheme.typography.titleSmall)
        day.loads.forEach { LoadRow(v.day.date, it, a) }
        Text(if (s.weekSaved > 0) "This week you used ${eur(s.weekSaved)} of your own sun." else "Tick when done. It counts toward your weekly score.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = a::openSetup).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Estimates use Dutch averages.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Setup", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Hero(day: SunDayUi, nowHour: Double?, sun: Color) {
    val v = day.verdict
    val noon = (v.day.sunrise.hour + v.day.sunset.hour) / 2.0
    val sunAt = nowHour?.coerceIn(v.day.sunrise.hour.toDouble(), v.day.sunset.hour + 1.0)
        ?: v.window?.let { (it.start.hour + it.endInclusive.hour) / 2.0 } ?: noon
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            AnimatedContent(v, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "headline") { d ->
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (d.cloudy) Icons.Filled.Cloud else Icons.Filled.WbSunny, null, Modifier.size(16.dp), tint = sun)
                        Text("  " + when (d.strength) {
                            Strength.STRONG -> "Strong sun · best window"
                            Strength.CLOUDY -> "Light clouds · short window"
                            Strength.DARK -> "Grey day"
                        }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(SunNudges.windowText(d)?.replace("–", " – ") ?: "Skip today", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                }
            }
            SunArc(v, sunAt, sun, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.outline)
            Text(if (v.strength == Strength.DARK) "Your panels will make less than your home already uses."
                else "Used yourself: about €0.28 a unit. Sent to the grid: about €0.02.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlanBanner(s: SunUiState, a: SunActions) {
    val t = s.tomorrow ?: return
    Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = a::openPlan).testTag("sun_plan_banner")) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (s.plannedTomorrow) Icons.Filled.Check else Icons.Filled.CalendarMonth, null)
            Column(Modifier.weight(1f)) {
                Text(if (s.plannedTomorrow) "Tomorrow is planned" else "Tomorrow's plan is ready", fontWeight = FontWeight.Bold)
                Text("${SunNudges.windowText(t.verdict)} · saves about ${eur(t.verdict.total)}", style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}

@Composable
private fun LoadRow(date: LocalDate, l: LoadUi, a: SunActions) {
    val p = l.planned
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.load.label, fontWeight = FontWeight.SemiBold)
                Text("${p.load.hint} ${SunNudges.hhmm(p.from)}–${SunNudges.hhmm(p.to)} · ${eur(p.saving)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            l.appLabel?.let { app -> FilledTonalButton(onClick = { a.openApp(p.load) }) { Text(app, maxLines = 1) } }
            DoneCheck(l.done, eur(p.saving), p.load.label) { a.toggleDone(date, p) }
        }
    }
}

/** The tick pops, and the saving floats up toward your weekly score. */
@Composable
private fun DoneCheck(done: Boolean, saving: String, label: String, onToggle: () -> Unit) {
    val pop by animateFloatAsState(if (done) 1.08f else 1f, tween(200), label = "pop")
    val float = remember { Animatable(1f) }
    LaunchedEffect(done) { if (done) { float.snapTo(0f); float.animateTo(1f, tween(900)) } }
    Box(contentAlignment = Alignment.Center) {
        IconToggleButton(checked = done, onCheckedChange = { onToggle() }, modifier = Modifier.scale(pop).testTag("sun_done_$label")) {
            Box(Modifier.size(36.dp).background(if (done) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, if (done) "Done: $label" else "Mark $label as done",
                    tint = if (done) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline)
            }
        }
        if (float.value < 1f) Text("+$saving", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.align(Alignment.TopCenter).graphicsLayer {
                translationY = -28.dp.toPx() * float.value; alpha = 1f - float.value
            })
    }
}

@Composable
private fun DarkDay(label: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Not worth shifting ${if (label == "Today" || label == "Tomorrow") label.lowercase() else "on $label"}", fontWeight = FontWeight.SemiBold)
                Text("Your panels will barely cover what your home already uses. Charge and wash whenever suits you. We won't send a notification.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
