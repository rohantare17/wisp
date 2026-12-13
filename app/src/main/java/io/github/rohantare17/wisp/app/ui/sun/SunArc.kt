package io.github.rohantare17.wisp.app.ui.sun

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rohantare17.wisp.app.sun.DayVerdict
import io.github.rohantare17.wisp.app.sun.Strength
import io.github.rohantare17.wisp.app.sun.SunNudges
import java.time.LocalTime

/**
 * The Energy tab's hero: the sun climbs along the day's arc (sunrise to sunset), the best window lights up behind
 * it, clouds drift in on a cloudy day and cover the sun on a dark one. The arc's height is the day's strength.
 *
 * Motion is short and plays once per day shown; only the rays turn slowly. Android's "remove animations" setting
 * scales Compose animations to zero, so everything simply appears in place.
 */
@Composable
fun SunArc(v: DayVerdict, sunAtHour: Double, sun: Color, ink: Color, muted: Color, modifier: Modifier = Modifier) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(v.day.date, v.strength) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(1600, easing = FastOutSlowInEasing))
    }
    val spin by rememberInfiniteTransition(label = "rays").animateFloat(
        0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart), label = "spin")
    val clouds by animateFloatAsState(if (v.cloudy && v.strength != Strength.DARK) 1f else 0f, tween(1000), label = "clouds")
    val dark by animateFloatAsState(if (v.strength == Strength.DARK) 1f else 0f, tween(1200), label = "dark")
    val text = rememberTextMeasurer()

    val rise = v.day.sunrise.hours(); val set = v.day.sunset.hours()
    fun t(hour: Double) = ((hour - rise) / (set - rise)).coerceIn(0.0, 1.0).toFloat()
    val win = v.window
    val description = win?.let { "Sun path with the best window ${SunNudges.windowText(v)}" } ?: "Low sun behind clouds, no useful window"

    Canvas(modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = description }) {
        val left = 16.dp.toPx(); val right = size.width - 16.dp.toPx()
        val ground = size.height - 26.dp.toPx()
        val peakY = ground - (0.25f + 0.95f * v.sunHeight.toFloat()) * (ground - 22.dp.toPx())
        val arc = Arc(Offset(left, ground), Offset((left + right) / 2, 2 * peakY - ground), Offset(right, ground))

        drawLine(muted.copy(alpha = 0.5f), Offset(0f, ground), Offset(size.width, ground), 1.dp.toPx())
        drawPath(arc.path(0f, 1f), muted, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f))))
        if (win != null) {
            val a = t(win.start.hours()); val b = t(win.endInclusive.hours())
            val end = a + (b - a) * progress.value
            if (end > a) drawPath(arc.path(a, end), sun, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        }
        val sunT = t(sunAtHour) * progress.value
        val at = arc.at(sunT)
        val sunColor = lerp(sun, muted, dark)
        translate(at.x, at.y) { drawSun(sunColor, spin) }
        if (clouds > 0f) drawClouds(muted, clouds, Offset(size.width * 0.62f, peakY + 18.dp.toPx()))
        if (dark > 0f) drawDarkCloud(muted, dark, Offset(at.x, at.y + 4.dp.toPx()))

        val first = kotlin.math.ceil(rise).toInt(); val last = kotlin.math.floor(set).toInt()
        for (h in first..last) if (h % 2 == 0) {
            val label = text.measure("%02d".format(h), TextStyle(fontSize = 11.sp, color = ink.copy(alpha = 0.6f)))
            val x = left + (right - left) * t(h.toDouble()) - label.size.width / 2f
            drawText(label, topLeft = Offset(x.coerceIn(0f, size.width - label.size.width), ground + 6.dp.toPx()))
        }
    }
}

/** A quadratic Bézier from sunrise to sunset. Its x is linear in t, so hours map straight onto the arc. */
private class Arc(val p0: Offset, val p1: Offset, val p2: Offset) {
    fun at(t: Float): Offset {
        val u = 1 - t
        return Offset(u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x, u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y)
    }
    fun path(from: Float, to: Float, steps: Int = 48) = Path().apply {
        val s = at(from); moveTo(s.x, s.y)
        for (i in 1..steps) { val p = at(from + (to - from) * i / steps); lineTo(p.x, p.y) }
    }
}

private fun DrawScope.drawSun(c: Color, spin: Float) {
    val r = 11.dp.toPx()
    rotate(spin, pivot = Offset.Zero) {
        for (i in 0 until 8) rotate(i * 45f, pivot = Offset.Zero) {
            drawLine(c, Offset(0f, -r - 6.dp.toPx()), Offset(0f, -r - 11.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
    }
    drawCircle(c, r, Offset.Zero)
}

private fun DrawScope.puff(c: Color, at: Offset, scale: Float) {
    val u = scale * density
    drawCircle(c, 11 * u, at + Offset(-14 * u, 0f))
    drawCircle(c, 14 * u, at + Offset(0f, -6 * u))
    drawCircle(c, 10 * u, at + Offset(16 * u, 1 * u))
    drawRoundRect(c, at + Offset(-24 * u, 0f), Size(50 * u, 11 * u), CornerRadius(5.5f * u))
}

private fun DrawScope.drawClouds(muted: Color, amount: Float, at: Offset) {
    val drift = (1 - amount) * 80.dp.toPx()
    puff(muted.copy(alpha = 0.9f * amount), at + Offset(drift, 0f), 1f)
    puff(muted.copy(alpha = 0.6f * amount), at + Offset(drift + 56.dp.toPx(), 26.dp.toPx()), 0.7f)
}

private fun DrawScope.drawDarkCloud(muted: Color, amount: Float, at: Offset) {
    val drift = (1 - amount) * -90.dp.toPx()
    puff(muted.copy(alpha = amount), at + Offset(drift, 0f), 1.6f)
}

private fun LocalTime.hours() = hour + minute / 60.0

private fun lerp(a: Color, b: Color, f: Float) = Color(
    a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f, a.alpha + (b.alpha - a.alpha) * f)
