package io.github.rohantare17.wisp

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.rohantare17.wisp.app.ui.go.LadderView
import io.github.rohantare17.wisp.app.ui.go.Segmented
import io.github.rohantare17.wisp.app.ui.theme.LocalPalette
import io.github.rohantare17.wisp.app.ui.theme.WispTheme

/**
 * Go's New / Classic switch (12 Dec 2026): New is the walk ladder with the map, Classic the best plan and the picks.
 * Remembered between visits. When New is final, Classic and this switch go.
 */
object GoView {
    fun isNew(c: Context) = Store.prefs(c).getBoolean("goLadder", true)
    fun setNew(c: Context, v: Boolean) = Store.prefs(c).edit().putBoolean("goLadder", v).apply()
}

@Composable
fun GoViewSwitch(isNew: Boolean, onSwitch: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("View", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        Segmented(listOf("New", "Classic"), if (isNew) 0 else 1, Color(LocalPalette.current.accent)) { onSwitch(it == 0) }
    }
}

/** What the classic screen hands to the Compose part. */
class LadderInput(val center: Place, val rows: List<ParkRow>, val stay: String, val balance: Float, val isNew: Boolean)

/**
 * Classic Go: draws the switch, and in New the walk ladder, in one ComposeView made once (so the map isn't rebuilt on
 * every change). Returns true when New drew the answer and the classic picks and list should stay hidden.
 */
internal fun MainActivity.renderLadder(center: Place, all: List<ParkRow>, hours: Double): Boolean {
    val isNew = GoView.isNew(this)
    if (ladderCompose == null) {
        val v = ComposeView(this)
        v.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this))
        v.setContent { WispTheme { ClassicLadderHost(ladderInput.value) } }
        val parent = parkPicks.parent as ViewGroup
        parent.addView(v, parent.indexOfChild(parkPicks), lp(top = 8))
        ladderCompose = v
    }
    val vis = if (isNew) View.GONE else View.VISIBLE
    findViewById<View>(R.id.park_scroll).findViewWithTag<View>("goModes")?.visibility = vis
    parkPicks.visibility = vis; parkResults.visibility = vis
    if (!isNew) { ladderInput.value = LadderInput(center, emptyList(), "", parkBalance.value, false); return false }
    parkAllLabel.visibility = View.GONE
    // The charging plan, once per place and stay; it calls renderPark() again when it's in.
    if (inNl(center) && officialFailed == null && goPlanCache?.key != goKey(center, hours)) all.firstOrNull()?.let { goPlan(center, hours, it) }
    ladderInput.value = LadderInput(center, all + goPlanRows(center, hours), parkHoursLabel(), parkBalance.value, true)
    return true
}

@Composable
private fun MainActivity.ClassicLadderHost(input: LadderInput?) {
    if (input == null) return
    Column {
        GoViewSwitch(input.isNew) { GoView.setNew(this@ClassicLadderHost, it); renderPark() }
        if (input.isNew) {
            Spacer(Modifier.height(8.dp))
            LadderView(input.center, input.rows, input.stay, input.balance, onDetails = { p ->
                MaterialAlertDialogBuilder(this@ClassicLadderHost).setTitle("🅿️ ${p.name}").setMessage(p.dialog)
                    .setPositiveButton("Navigate") { _, _ -> navigate(p.lat, p.lon, p.name) }
                    .setNegativeButton("Close", null).show()
            }, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
