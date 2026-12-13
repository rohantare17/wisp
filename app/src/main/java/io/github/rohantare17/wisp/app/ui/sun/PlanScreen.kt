package io.github.rohantare17.wisp.app.ui.sun

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rohantare17.wisp.app.sun.DayVerdict
import io.github.rohantare17.wisp.app.sun.Load
import io.github.rohantare17.wisp.app.sun.SunNudges
import io.github.rohantare17.wisp.app.sun.eur
import io.github.rohantare17.wisp.app.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import java.time.LocalTime

@Composable
fun PlanRouteScreen(vm: SunViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    // Reminders are notifications: ask on Android 13+ at the moment they're wanted, not at app start.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.planTomorrow() }
    PlanContent(s, onPlan = {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.planTomorrow()
    }, onUnplan = vm::unplanTomorrow, openApp = vm::openApp)
}

/** Tomorrow's plan: the day's timeline with each load as a block, biggest saving first, and one "Plan it". */
@Composable
fun PlanContent(s: SunUiState, onPlan: () -> Unit, onUnplan: () -> Unit, openApp: (Load) -> Unit) {
    val day = s.tomorrow
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("screen_Plan"),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (day == null || !SunNudges.worthIt(day.verdict)) {
            Text("Tomorrow's plan", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Tomorrow isn't worth planning: your panels will barely cover what your home already uses.")
        } else PlanBody(s, day, onPlan, onUnplan, openApp)
    }
}

@Composable
private fun PlanBody(s: SunUiState, day: SunDayUi, onPlan: () -> Unit, onUnplan: () -> Unit, openApp: (Load) -> Unit) {
    val v = day.verdict
    val total = remember(v) { Animatable(0f) }
    LaunchedEffect(v) { total.animateTo(v.total.toFloat(), tween(900, easing = FastOutSlowInEasing)) }
    Column {
        Text(v.day.date.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() } + " · " +
            if (v.cloudy) "Light clouds" else "Strong sun", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Tomorrow's plan", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Saves about ${eur(total.value.toDouble())} compared with running these in the evening.",
            style = MaterialTheme.typography.bodyLarge)
    }
    Timeline(v)
    day.loads.forEach { l ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).background(blockColor(l.planned.load), RoundedCornerShape(6.dp)))
                    Column(Modifier.weight(1f)) {
                        Text(l.planned.load.label, fontWeight = FontWeight.SemiBold)
                        Text("${l.planned.load.hint} ${SunNudges.hhmm(l.planned.from)}–${SunNudges.hhmm(l.planned.to)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(eur(l.planned.saving), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                l.appLabel?.let { app ->
                    FilledTonalButton(onClick = { openApp(l.planned.load) }, modifier = Modifier.fillMaxWidth()) { Text("Open $app") }
                }
            }
        }
    }
    AnimatedContent(s.plannedTomorrow, label = "plan") { planned ->
        if (planned) OutlinedButton(onClick = onUnplan, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sun_unplan")) {
            Icon(Icons.Filled.Check, null); Text("  ${v.loads.size} reminders set · tap to undo")
        } else Button(onClick = onPlan, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sun_plan_it")) {
            Text("Plan it", fontSize = 16.sp)
        }
    }
}

/** Sunlight per hour as bars, the loads as blocks that slide in one after another (biggest first). */
@Composable
private fun Timeline(v: DayVerdict) {
    val sun = Color(LocalPalette.current.accent3)
    val from = v.day.sunrise.hour; val to = v.day.sunset.hour + 1
    val span = (to - from).coerceAtLeast(1)
    val hours = v.day.hours.filter { it.time.hour in from until to }
    val peak = hours.maxOfOrNull { it.wm2 }?.coerceAtLeast(1.0) ?: 1.0
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                hours.forEach { h ->
                    val inWindow = v.window?.let { h.time >= it.start && h.time < it.endInclusive } == true
                    Box(Modifier.weight(1f).fillMaxHeight((h.wm2 / peak).toFloat().coerceIn(0.04f, 1f))
                        .background(if (inWindow) sun else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)))
                }
            }
            v.loads.forEachIndexed { i, p ->
                val slide = remember(v) { Animatable(0f) }
                LaunchedEffect(v) { delay(250L + i * 220L); slide.animateTo(1f, tween(450, easing = FastOutSlowInEasing)) }
                BoxWithConstraints(Modifier.fillMaxWidth().height(28.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))) {
                    val x = maxWidth * (hourOf(p.from) - from).toFloat() / span
                    val w = maxWidth * (hourOf(p.to) - hourOf(p.from)).toFloat() / span
                    Box(Modifier.offset(x = x).width(w).fillMaxHeight()
                        .graphicsLayer { alpha = slide.value; translationX = (1 - slide.value) * -24.dp.toPx() }
                        .background(blockColor(p.load), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Text(p.load.label.substringBefore(' '), color = blockInk(p.load), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                (from..to step 2).forEach { Text("%02d".format(it), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

private fun hourOf(t: LocalTime) = t.hour + t.minute / 60.0

@Composable
private fun blockInk(l: Load) = if (l == Load.CAR) MaterialTheme.colorScheme.onPrimary else Color.White

@Composable
private fun blockColor(l: Load) = when (l) {
    Load.CAR -> MaterialTheme.colorScheme.primary
    Load.HEAT -> Color(0xFFD9822B)
    Load.APPLIANCES -> Color(0xFF3B6FB6)
}
