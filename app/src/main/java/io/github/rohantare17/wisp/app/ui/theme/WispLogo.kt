package io.github.rohantare17.wisp.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val WispGreen = Color(0xFF1D9E75)

/** The wordmark: "Wis" + the P as a parking sign (our green, not the road-sign blue), with the line underneath. */
@Composable
fun WispLogo(modifier: Modifier = Modifier, tagline: Boolean = true) {
    Column(modifier.testTag("logo").semantics(mergeDescendants = true) { contentDescription = "Wisp, wisely parked" },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Wis", fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Box(Modifier.size(24.dp).background(WispGreen, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                Text("P", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (tagline) Text("wisely parked", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
    }
}
