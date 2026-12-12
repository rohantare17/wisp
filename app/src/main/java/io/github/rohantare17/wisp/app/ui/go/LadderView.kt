package io.github.rohantare17.wisp.app.ui.go

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rohantare17.wisp.Notifier
import io.github.rohantare17.wisp.ParkOptions
import io.github.rohantare17.wisp.ParkRow
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.WalkLadder
import io.github.rohantare17.wisp.WalkRoutes
import io.github.rohantare17.wisp.app.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Go, the new view (12 Dec 2026): a map with one price pin per step and the walking route, and one card. "Walk more"
 * lands on the next real saving, "Walk less" goes back; the card opens on the best balance. Parking and charging are
 * one number: parking, plus charging when it beats home.
 */
@Composable
fun LadderView(
    center: Place,
    rows: List<ParkRow>,
    stayLabel: String,
    balance: Float,
    onDetails: (ParkRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pal = LocalPalette.current
    val accent = Color(pal.accent)
    var mode by rememberSaveable { mutableStateOf(WalkLadder.Charge.IF_IT_PAYS) }
    var asList by rememberSaveable { mutableStateOf(false) }
    val steps = remember(rows, mode) { WalkLadder.build(rows, mode) }
    var sel by rememberSaveable(center.lat, center.lon, steps.size, mode) { mutableIntStateOf(WalkLadder.startIndex(steps, balance)) }
    if (sel !in steps.indices) sel = WalkLadder.startIndex(steps, balance)
    val step = steps.getOrNull(sel)

    // The answer first, the map a frame later; the route of the selected step in the background.
    var showMap by remember { mutableStateOf(false) }
    var mapReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; showMap = true }
    var route by remember { mutableStateOf<List<Pair<Double, Double>>?>(null) }
    LaunchedEffect(step?.row?.lat, step?.row?.lon, center) {
        val s = step ?: return@LaunchedEffect
        route = WalkRoutes.cached(s.row.lat, s.row.lon, center.lat, center.lon)
        if (route == null) route = withContext(Dispatchers.IO) { WalkRoutes.path(s.row.lat, s.row.lon, center.lat, center.lon) }
    }
    val mapAlpha by animateFloatAsState(if (mapReady) 1f else 0f, tween(350), label = "map")

    Card(modifier = modifier.fillMaxWidth().testTag("go_ladder")) {
        Column {
            Box(Modifier.fillMaxWidth().height(230.dp).background(Color(pal.surface))) {
                if (showMap && steps.isNotEmpty()) LadderMap(center, steps, sel, route, pal.accent,
                    onSelect = { sel = it }, onReady = { mapReady = true },
                    modifier = Modifier.fillMaxSize().alpha(mapAlpha))
            }
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${center.name.substringBefore(",")} · $stayLabel", style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Segmented(listOf("Card", "List"), if (asList) 1 else 0, accent) { asList = it == 1 }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == WalkLadder.Charge.IF_IT_PAYS, onClick = { mode = WalkLadder.Charge.IF_IT_PAYS },
                        label = { Text("Charge if it pays") }, modifier = Modifier.testTag("ladder_charge"))
                    FilterChip(selected = mode == WalkLadder.Charge.PARK_ONLY, onClick = { mode = WalkLadder.Charge.PARK_ONLY },
                        label = { Text("Park only") }, modifier = Modifier.testTag("ladder_park_only"))
                }
                if (step == null) {
                    Text("No car park with a known price nearby yet.", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp))
                    return@Column
                }
                AnimatedContent(asList, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "view") { list ->
                    if (list) LadderList(steps, sel, accent) { sel = it }
                    else StepCard(steps, sel, accent, onDetails) { sel = it }
                }
                NavigateButton(step)
            }
        }
    }
}

@Composable
private fun StepCard(steps: List<WalkLadder.Step>, sel: Int, accent: Color, onDetails: (ParkRow) -> Unit, go: (Int) -> Unit) {
    val s = steps[sel]
    Column(Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).clickable { onDetails(s.row) }) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("ladder_name"))
                Text("${WalkLadder.dist(s.walkM)} · ${ParkOptions.walkText(s.row)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(WalkLadder.money(s.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("ladder_total"))
        }
        Text(WalkLadder.chargeText(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val isStart = sel == WalkLadder.startIndex(steps)
            if (isStart) Badge("Best balance", accent)
            WalkLadder.savesText(s)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF2CF58C), fontWeight = FontWeight.Medium) }
                ?: Text("Closest option", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            WalkLadder.perKmText(s)?.let { Text("  $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.indices.forEach { k ->
                Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (k <= sel) accent else MaterialTheme.colorScheme.outline))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (sel > 0) go(sel - 1) }, modifier = Modifier.weight(1f).testTag("ladder_less")) {
                if (sel > 0) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Spacer(Modifier.width(4.dp))
                    Text("Walk less · −${WalkLadder.dist(s.addM)}", maxLines = 1)
                } else Text("Closest reached", maxLines = 1)
            }
            OutlinedButton(onClick = { if (sel < steps.lastIndex) go(sel + 1) }, modifier = Modifier.weight(1f).testTag("ladder_more")) {
                if (sel < steps.lastIndex) {
                    Text("Walk more · +${WalkLadder.dist(steps[sel + 1].addM)}", maxLines = 1); Spacer(Modifier.width(4.dp))
                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null)
                } else Text("Cheapest reached", maxLines = 1)
            }
        }
    }
}

@Composable
private fun LadderList(steps: List<WalkLadder.Step>, sel: Int, accent: Color, pick: (Int) -> Unit) {
    Column(Modifier.padding(top = 10.dp)) {
        steps.forEachIndexed { k, s ->
            val on = k == sel
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .then(if (on) Modifier.border(2.dp, accent, RoundedCornerShape(10.dp)) else Modifier)
                .clickable { pick(k) }.padding(horizontal = 10.dp, vertical = 9.dp).testTag("ladder_row"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(WalkLadder.dist(s.walkM), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        if (s.charges) Icon(Icons.Filled.Bolt, "charges", tint = Color(0xFF2CF58C), modifier = Modifier.padding(start = 2.dp))
                    }
                    Text(listOfNotNull(ParkOptions.walkText(s.row), WalkLadder.savesText(s)?.substringAfter("· ")).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(WalkLadder.money(s.total), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun NavigateButton(s: WalkLadder.Step) {
    val ctx = LocalContext.current
    Button(onClick = {
        try { ctx.startActivity(Notifier.navigateIntent(s.row.lat, s.row.lon, s.name)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(ctx, "No maps app found", Toast.LENGTH_LONG).show() }
    }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("ladder_navigate"),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
        Icon(Icons.Filled.Navigation, null); Spacer(Modifier.width(6.dp)); Text("Navigate in Google Maps")
    }
}

@Composable
private fun Badge(text: String, accent: Color) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = accent,
        modifier = Modifier.padding(end = 8.dp).border(1.dp, accent, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** Small two-way switch: Card / List, New / Classic. */
@Composable
fun Segmented(labels: List<String>, selected: Int, accent: Color, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))) {
        labels.forEachIndexed { k, l ->
            TextButton(onClick = { onPick(k) }, modifier = Modifier.height(32.dp).testTag("seg_$l")
                .background(if (k == selected) accent.copy(alpha = 0.22f) else Color.Transparent),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
                Text(l, style = MaterialTheme.typography.labelMedium,
                    color = if (k == selected) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
