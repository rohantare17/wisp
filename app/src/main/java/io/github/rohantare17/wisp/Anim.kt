package io.github.rohantare17.wisp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Base for small looping canvas animations that only run while visible on screen. */
abstract class LoopView(ctx: Context) : View(ctx) {
    private val start = System.nanoTime()
    protected val dp = ctx.resources.displayMetrics.density
    protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
    protected fun t(): Float = (System.nanoTime() - start) / 1_000_000_000f
    var running = true

    final override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        frame(canvas, t())
        if (running && isShown) postInvalidateOnAnimation()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    abstract fun frame(c: Canvas, t: Float)
}

/** Draws a friendly little hatchback. (x, groundY) = rear-bottom corner; w = length. */
internal fun drawCar(c: Canvas, p: Paint, x: Float, groundY: Float, w: Float, body: Int, glass: Int, wheel: Int, spin: Float) {
    val h = w * 0.42f
    val wheelR = w * 0.12f
    val bodyTop = groundY - wheelR - h * 0.55f
    p.style = Paint.Style.FILL
    p.color = body
    c.drawRoundRect(RectF(x, bodyTop, x + w, groundY - wheelR * 0.6f), w * 0.12f, w * 0.12f, p)
    val cabin = Path().apply {
        moveTo(x + w * 0.18f, bodyTop + 1)
        lineTo(x + w * 0.32f, bodyTop - h * 0.42f)
        lineTo(x + w * 0.68f, bodyTop - h * 0.42f)
        lineTo(x + w * 0.86f, bodyTop + 1)
        close()
    }
    c.drawPath(cabin, p)
    p.color = glass
    val win = Path().apply {
        moveTo(x + w * 0.26f, bodyTop - 1)
        lineTo(x + w * 0.35f, bodyTop - h * 0.32f)
        lineTo(x + w * 0.49f, bodyTop - h * 0.32f)
        lineTo(x + w * 0.49f, bodyTop - 1)
        close()
        moveTo(x + w * 0.53f, bodyTop - 1)
        lineTo(x + w * 0.53f, bodyTop - h * 0.32f)
        lineTo(x + w * 0.66f, bodyTop - h * 0.32f)
        lineTo(x + w * 0.78f, bodyTop - 1)
        close()
    }
    c.drawPath(win, p)
    // headlight
    p.color = Color.argb(230, 255, 240, 170)
    c.drawCircle(x + w * 0.95f, bodyTop + h * 0.18f, w * 0.035f, p)
    for (cx in floatArrayOf(x + w * 0.24f, x + w * 0.78f)) {
        p.color = wheel
        c.drawCircle(cx, groundY - wheelR, wheelR, p)
        p.color = body
        c.drawCircle(cx, groundY - wheelR, wheelR * 0.45f, p)
        p.color = wheel
        p.strokeWidth = wheelR * 0.18f
        for (k in 0 until 3) {
            val a = spin + k * (2 * PI / 3).toFloat()
            c.drawLine(cx, groundY - wheelR, cx + cos(a) * wheelR * 0.4f, groundY - wheelR + sin(a) * wheelR * 0.4f, p)
        }
    }
}

/**
 * The "thinking" animation in answers, chosen by what was asked:
 * DRIVE (trips, places), PARK (parking: drives into a bay), CHARGE (cable with flowing charge, battery filling).
 */
class SceneView(ctx: Context, private val kind: Kind, private val pal: Palette) : LoopView(ctx) {
    enum class Kind { DRIVE, PARK, CHARGE }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (78 * dp).toInt())
    }

    override fun frame(c: Canvas, t: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        val ground = h - 10 * dp
        val carW = 64 * dp
        // road
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2 * dp
        p.color = pal.outline
        p.pathEffect = null
        c.drawLine(0f, ground, w, ground, p)
        when (kind) {
            Kind.DRIVE -> {
                p.pathEffect = DashPathEffect(floatArrayOf(14 * dp, 12 * dp), -(t * 85 * dp) % (26 * dp))
                p.color = pal.muted
                c.drawLine(0f, ground + 6 * dp, w, ground + 6 * dp, p)
                p.pathEffect = null
                // passing posts
                p.style = Paint.Style.FILL
                for (k in 0 until 4) {
                    val px = w - ((t * 50 * dp + k * w / 4) % (w + 20 * dp))
                    p.color = pal.outline
                    c.drawRect(px, ground - 26 * dp, px + 3 * dp, ground, p)
                    c.drawCircle(px + 1.5f * dp, ground - 30 * dp, 7 * dp, p)
                }
                val bob = sin(t * 9) * 0.8f * dp
                drawCar(c, p, w * 0.32f, ground + bob, carW, pal.primary, pal.bg, pal.text, t * 7)
            }
            Kind.PARK -> {
                val bayX = w * 0.62f
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.5f * dp
                p.color = pal.accent2
                c.drawLine(bayX, ground, bayX, ground - 40 * dp, p)
                c.drawLine(bayX + carW + 22 * dp, ground, bayX + carW + 22 * dp, ground - 40 * dp, p)
                // P sign
                p.style = Paint.Style.FILL
                p.color = pal.accent2
                val sx = bayX + carW + 34 * dp
                c.drawRoundRect(RectF(sx, ground - 58 * dp, sx + 22 * dp, ground - 36 * dp), 5 * dp, 5 * dp, p)
                c.drawRect(sx + 10 * dp, ground - 36 * dp, sx + 12 * dp, ground, p)
                p.color = pal.bg
                p.textSize = 15 * dp
                p.isFakeBoldText = true
                c.drawText("P", sx + 6 * dp, ground - 41 * dp, p)
                p.isFakeBoldText = false
                // drive in, ease out, wait, repeat
                val cycle = 3.8f
                val k = (t % cycle) / cycle
                val move = min(1f, k / 0.7f)
                val ease = 1 - (1 - move) * (1 - move) * (1 - move)
                val x = -carW + (bayX + 11 * dp + carW) * ease
                drawCar(c, p, x, ground, carW, pal.primary, pal.bg, pal.text, x / (8 * dp))
            }
            Kind.CHARGE -> {
                // charging post
                p.style = Paint.Style.FILL
                p.color = pal.accent2
                val px = w * 0.16f
                c.drawRoundRect(RectF(px, ground - 52 * dp, px + 22 * dp, ground), 6 * dp, 6 * dp, p)
                p.color = pal.bg
                val bolt = Path().apply {
                    moveTo(px + 13 * dp, ground - 46 * dp); lineTo(px + 6 * dp, ground - 33 * dp)
                    lineTo(px + 11 * dp, ground - 33 * dp); lineTo(px + 8 * dp, ground - 22 * dp)
                    lineTo(px + 16 * dp, ground - 37 * dp); lineTo(px + 11 * dp, ground - 37 * dp); close()
                }
                c.drawPath(bolt, p)
                // car
                val cx = w * 0.52f
                drawCar(c, p, cx, ground, carW, pal.primary, pal.bg, pal.text, 0f)
                // cable with flowing charge
                val cable = Path().apply {
                    moveTo(px + 22 * dp, ground - 30 * dp)
                    cubicTo(px + 60 * dp, ground + 6 * dp, cx - 30 * dp, ground + 6 * dp, cx + 4 * dp, ground - 20 * dp)
                }
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3 * dp
                p.color = pal.muted
                c.drawPath(cable, p)
                p.pathEffect = DashPathEffect(floatArrayOf(4 * dp, 14 * dp), -(t * 36 * dp) % (18 * dp))
                p.color = pal.accent3
                p.strokeWidth = 4 * dp
                c.drawPath(cable, p)
                p.pathEffect = null
                // battery filling
                val bx = cx + carW + 18 * dp
                val by = ground - 46 * dp
                val bw = 46 * dp; val bh = 22 * dp
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2 * dp
                p.color = pal.text
                c.drawRoundRect(RectF(bx, by, bx + bw, by + bh), 4 * dp, 4 * dp, p)
                p.style = Paint.Style.FILL
                c.drawRect(bx + bw, by + bh * 0.3f, bx + bw + 4 * dp, by + bh * 0.7f, p)
                val level = 0.15f + 0.85f * ((t % 4.5f) / 4.5f)
                p.color = pal.primary
                c.drawRoundRect(RectF(bx + 3 * dp, by + 3 * dp, bx + 3 * dp + (bw - 6 * dp) * level, by + bh - 3 * dp), 2 * dp, 2 * dp, p)
            }
        }
    }
}

/** Live charging hero: battery fills to the current level with a shimmer, bolt pulses. */
class ChargingView(ctx: Context, private val pal: Palette) : LoopView(ctx) {
    var pct = 0f
        set(v) { field = v.coerceIn(0f, 100f); invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (60 * dp).toInt())
    }

    override fun frame(c: Canvas, t: Float) {
        val w = width.toFloat() - 10 * dp; val h = height.toFloat() - 8 * dp
        val r = RectF(0f, 4 * dp, w, 4 * dp + h)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.5f * dp
        p.color = pal.text
        c.drawRoundRect(r, 12 * dp, 12 * dp, p)
        p.style = Paint.Style.FILL
        c.drawRoundRect(RectF(w + 2 * dp, r.centerY() - 9 * dp, w + 8 * dp, r.centerY() + 9 * dp), 3 * dp, 3 * dp, p)
        val inner = RectF(r.left + 5 * dp, r.top + 5 * dp, r.left + 5 * dp + (r.width() - 10 * dp) * pct / 100f, r.bottom - 5 * dp)
        p.color = pal.primary
        c.drawRoundRect(inner, 8 * dp, 8 * dp, p)
        // shimmer travelling through the charged part
        if (inner.width() > 20 * dp) {
            val sx = inner.left + ((t * 0.35f) % 1f) * inner.width()
            p.shader = RadialGradient(sx, inner.centerY(), 40 * dp, Color.argb(110, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRoundRect(inner, 8 * dp, 8 * dp, p)
            p.shader = null
        }
        // pulsing bolt
        val s = 1f + 0.12f * sin(t * 3f)
        val bx = r.centerX(); val by = r.centerY()
        c.save(); c.scale(s, s, bx, by)
        p.color = pal.onPrimaryOn(pct > 50)
        val bolt = Path().apply {
            moveTo(bx + 4 * dp, by - 16 * dp); lineTo(bx - 9 * dp, by + 2 * dp); lineTo(bx - 1 * dp, by + 2 * dp)
            lineTo(bx - 4 * dp, by + 16 * dp); lineTo(bx + 9 * dp, by - 2 * dp); lineTo(bx + 1 * dp, by - 2 * dp); close()
        }
        c.drawPath(bolt, p)
        c.restore()
    }
}

/** Theme ambience behind the screen: drifting aurora glows, or falling snow with twinkling lights. */
class AmbientView(ctx: Context, private val pal: Palette, private val lights: Boolean, private val subtle: Boolean = false) : LoopView(ctx) {
    private val flakes = Array(if (subtle) 25 else 70) { floatArrayOf(Math.random().toFloat(), Math.random().toFloat(), 0.4f + Math.random().toFloat(), Math.random().toFloat()) }

    init { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun frame(c: Canvas, t: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0) return
        when (pal.id) {
            "aurora" -> {
                val blobs = listOf(
                    Triple(Color.argb(120, 24, 201, 154), 0.15f, 0.05f),
                    Triple(Color.argb(110, 58, 107, 255), 0.85f, 0.10f),
                    Triple(Color.argb(100, 139, 92, 246), 0.5f, 0.22f),
                )
                blobs.forEachIndexed { i, (col, fx, fy) ->
                    val cx = w * fx + sin(t * 0.4f + i * 2) * w * 0.12f
                    val cy = h * fy + cos(t * 0.33f + i) * h * 0.04f
                    val rad = w * 0.55f
                    p.shader = RadialGradient(cx, cy, rad, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    c.drawCircle(cx, cy, rad, p)
                }
                p.shader = null
            }
            "winter" -> {
                p.style = Paint.Style.FILL
                for (f in flakes) {
                    val speed = 34 * dp * f[2]
                    val y = ((f[1] * h + t * speed) % (h + 10 * dp)) - 5 * dp
                    val x = f[0] * w + sin(t * 0.9f + f[3] * 6) * 10 * dp
                    p.color = Color.argb(((90 + 120 * f[2] / 1.4f) * (if (subtle) 0.35f else 1f)).toInt().coerceAtMost(220), 255, 255, 255)
                    c.drawCircle(x, y, 1.2f * dp + f[2] * 1.4f * dp, p)
                }
                if (lights) {
                    val cols = intArrayOf(0xFFF2C14E.toInt(), 0xFFE8404F.toInt(), 0xFFFFF4E2.toInt(), 0xFF5FD39A.toInt())
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.5f * dp
                    p.color = Color.argb(160, 60, 90, 78)
                    val wire = Path().apply {
                        moveTo(0f, 6 * dp)
                        var x = 0f
                        while (x < w) { quadTo(x + 45 * dp, 30 * dp, x + 90 * dp, 8 * dp); x += 90 * dp }
                    }
                    c.drawPath(wire, p)
                    p.style = Paint.Style.FILL
                    var i = 0
                    var x = 22 * dp
                    while (x < w) {
                        val phase = (x / (90 * dp)) % 1f
                        val y = 8 * dp + 18 * dp * (1 - (2 * phase - 1) * (2 * phase - 1)) * 0.9f
                        val on = 0.55f + 0.45f * sin(t * 1.5f + i * 1.7f)
                        val col = cols[i % cols.size]
                        p.shader = RadialGradient(x, y + 4 * dp, 14 * dp, Color.argb((90 * on).toInt(), Color.red(col), Color.green(col), Color.blue(col)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                        c.drawCircle(x, y + 4 * dp, 14 * dp, p)
                        p.shader = null
                        p.color = Color.argb((140 + 115 * on).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                        c.drawCircle(x, y + 4 * dp, 4.5f * dp, p)
                        x += 44 * dp; i++
                    }
                }
            }
            else -> running = false
        }
    }
}

/**
 * Chat's "thinking" animation (Rohan picked option B, 6 Dec): a tiny EV drives along a moving road to a charging
 * pole, plugs in and sparks, then does it again. The line under it says what the app is checking right now.
 */
class RoadTripView(ctx: Context, private val pal: Palette) : LoopView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (72 * dp).toInt())
    }

    override fun frame(c: Canvas, t: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        val ground = h - 12 * dp
        val carW = 58 * dp
        val cycle = 3.4f
        val k = (t % cycle) / cycle
        val driving = k < 0.68f
        // Road: dashes stream past while driving, stand still while charging.
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp; p.pathEffect = null; p.color = pal.outline
        c.drawLine(0f, ground, w, ground, p)
        val roll = if (driving) t * 90 * dp else 0f
        p.pathEffect = DashPathEffect(floatArrayOf(12 * dp, 12 * dp), -roll % (24 * dp))
        p.color = pal.muted
        c.drawLine(0f, ground + 6 * dp, w, ground + 6 * dp, p)
        p.pathEffect = null
        // Charging pole with a bolt, at the right.
        val px = w - 44 * dp
        p.style = Paint.Style.FILL; p.color = pal.accent2
        c.drawRoundRect(RectF(px, ground - 48 * dp, px + 20 * dp, ground), 6 * dp, 6 * dp, p)
        p.color = pal.bg
        c.drawPath(Path().apply {
            moveTo(px + 12 * dp, ground - 43 * dp); lineTo(px + 5 * dp, ground - 30 * dp); lineTo(px + 10 * dp, ground - 30 * dp)
            lineTo(px + 7 * dp, ground - 19 * dp); lineTo(px + 15 * dp, ground - 34 * dp); lineTo(px + 10 * dp, ground - 34 * dp); close()
        }, p)
        // The car eases in from the left and stops just before the pole.
        val stopX = px - carW - 14 * dp
        val move = min(1f, k / 0.68f)
        val ease = 1 - (1 - move) * (1 - move) * (1 - move)
        val x = -carW + (stopX + carW) * ease
        val bob = if (driving) sin(t * 10) * 0.8f * dp else 0f
        drawCar(c, p, x, ground + bob, carW, pal.primary, pal.bg, pal.text, x / (7 * dp))
        if (!driving) {
            // Plugged in: a short cable, then a spark burst at the pole.
            val s = (k - 0.68f) / 0.32f
            p.style = Paint.Style.STROKE; p.strokeWidth = 3 * dp; p.color = pal.accent3
            c.drawLine(x + carW, ground - 18 * dp, px, ground - 26 * dp, p)
            val cx = px + 10 * dp; val cy = ground - 56 * dp
            val r = (6 + 14 * s) * dp
            p.strokeWidth = 2.5f * dp
            p.alpha = (255 * (1 - s)).toInt().coerceIn(0, 255)
            for (n in 0 until 8) {
                val a = (n * PI / 4).toFloat()
                c.drawLine(cx + cos(a) * r * 0.45f, cy + sin(a) * r * 0.45f, cx + cos(a) * r, cy + sin(a) * r, p)
            }
            p.alpha = 255
        }
    }
}
