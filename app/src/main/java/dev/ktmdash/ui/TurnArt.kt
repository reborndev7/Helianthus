package dev.ktmdash.ui

import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.compose.material3.Icon
import android.annotation.SuppressLint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import kotlin.math.cos
import kotlin.math.sin

/**
 * A phone-side drawing of the dash's turn picture, so previews show the arrow instead of
 * its name. Approximates the firmware art (the exact bitmaps live on the bike): the
 * direction, the roundabout exit and the lane side match what the dash will show.
 */
@Composable
fun TurnGlyph(icon: TurnIcon, color: Color, size: Dp = 56.dp, modifier: Modifier = Modifier) {
    // Drawn to match the dash's own arrows (docs/dash-reference/icons, converted by tools/svg2vd.py).
    val ctx = LocalContext.current
    @SuppressLint("DiscouragedApi")
    val id = remember(icon) { ctx.resources.getIdentifier("turn_${icon.name.lowercase()}", "drawable", ctx.packageName) }
    if (id != 0) Icon(painterResource(id), null, modifier.size(size), tint = color)
    else Canvas(modifier.size(size)) { drawTurn(icon, color) }
}

private fun DrawScope.drawTurn(icon: TurnIcon, color: Color) {
    val w = size.minDimension
    val stroke = Stroke(w * .11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val faint = color.copy(alpha = .3f)
    fun p(x: Float, y: Float) = Offset(x * w, y * w)

    /** Stem up from the bottom, then a leg at [deg] (0 up, + right), arrowhead at its end. */
    fun bend(deg: Float, legColor: Color = color, stem: Float = .5f) {
        val a = Math.toRadians(deg.toDouble())
        val start = p(.5f, .92f)
        val knee = p(.5f, stem)
        val tip = Offset(knee.x + (sin(a) * w * .34f).toFloat(), knee.y - (cos(a) * w * .34f).toFloat())
        drawPath(Path().apply { moveTo(start.x, start.y); lineTo(knee.x, knee.y); lineTo(tip.x, tip.y) }, legColor, style = stroke)
        head(tip, a, legColor)
    }

    fun uturn(right: Boolean) {
        val s = if (right) 1f else -1f
        val x0 = .5f - .14f * s
        val x1 = .5f + .14f * s
        drawPath(Path().apply {
            moveTo(x0 * w, .92f * w); lineTo(x0 * w, .38f * w)
            arcTo(Rect(minOf(x0, x1) * w, .24f * w, maxOf(x0, x1) * w, .52f * w), if (right) 180f else 0f, 180f * s, false)
            lineTo(x1 * w, .62f * w)
        }, color, style = stroke)
        head(p(x1, .66f), Math.PI, color)
    }

    fun roundabout(exit: Int, leftHand: Boolean) {
        val c = p(.5f, .5f)
        val r = w * .17f
        drawCircle(color, r, c, style = stroke)
        drawLine(color, p(.5f, .94f), Offset(c.x, c.y + r), stroke.width, StrokeCap.Round)
        // Left-hand traffic goes clockwise, so exit 1 is on the left; right-hand mirrors it.
        val deg = ((exit - 1) * 90f - 90f).coerceIn(-90f, 180f) * (if (leftHand) 1f else -1f)
        val a = Math.toRadians(deg.toDouble())
        val from = Offset(c.x + (sin(a) * r).toFloat(), c.y - (cos(a) * r).toFloat())
        val tip = Offset(c.x + (sin(a) * w * .42f).toFloat(), c.y - (cos(a) * w * .42f).toFloat())
        drawLine(color, from, tip, stroke.width, StrokeCap.Round)
        head(tip, a, color)
    }

    val n = icon.name
    when {
        n.startsWith("RAB_SECT_") -> {
            val (exit, side) = n.removePrefix("RAB_SECT_").split('_')
            roundabout(exit.toInt(), side == "LH")
        }
        else -> when (icon) {
            TurnIcon.GO_STRAIGHT, TurnIcon.HEAD_TO, TurnIcon.START -> bend(0f)
            TurnIcon.LIGHT_RIGHT -> bend(45f)
            TurnIcon.QUITE_RIGHT -> bend(90f)
            TurnIcon.HEAVY_RIGHT -> bend(135f, stem = .4f)
            TurnIcon.LIGHT_LEFT -> bend(-45f)
            TurnIcon.QUITE_LEFT -> bend(-90f)
            TurnIcon.HEAVY_LEFT -> bend(-135f, stem = .4f)
            TurnIcon.UTURN_RIGHT -> uturn(true)
            TurnIcon.UTURN_LEFT -> uturn(false)
            TurnIcon.KEEP_RIGHT, TurnIcon.HIGHWAY_KEEP_RIGHT, TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE, TurnIcon.ENTER_HIGHWAY_RIGHT_LANE ->
                { bend(-28f, faint, .55f); bend(28f, color, .55f) }
            TurnIcon.KEEP_LEFT, TurnIcon.HIGHWAY_KEEP_LEFT, TurnIcon.LEAVE_HIGHWAY_LEFT_LANE, TurnIcon.ENTER_HIGHWAY_LEFT_LANE ->
                { bend(28f, faint, .55f); bend(-28f, color, .55f) }
            TurnIcon.KEEP_MIDDLE -> { bend(-30f, faint, .55f); bend(30f, faint, .55f); bend(0f) }
            TurnIcon.END -> {
                drawCircle(color, w * .3f, p(.5f, .5f), style = stroke)
                drawCircle(color, w * .1f, p(.5f, .5f))
            }
            TurnIcon.PASS_STATION -> {
                drawLine(color, p(.5f, .92f), p(.5f, .08f), stroke.width, StrokeCap.Round)
                drawCircle(Color.Black, w * .14f, p(.5f, .5f))
                drawCircle(color, w * .14f, p(.5f, .5f), style = stroke)
            }
            TurnIcon.FERRY -> for (y in listOf(.38f, .6f)) drawPath(Path().apply {
                moveTo(.12f * w, y * w)
                cubicTo(.28f * w, (y - .1f) * w, .34f * w, (y + .1f) * w, .5f * w, y * w)
                cubicTo(.66f * w, (y - .1f) * w, .72f * w, (y + .1f) * w, .88f * w, y * w)
            }, color, style = stroke)
            TurnIcon.CHANGE_LINE -> {
                drawLine(color, p(.2f, .35f), p(.8f, .35f), stroke.width, StrokeCap.Round); head(p(.84f, .35f), Math.PI / 2, color)
                drawLine(color, p(.8f, .65f), p(.2f, .65f), stroke.width, StrokeCap.Round); head(p(.16f, .65f), -Math.PI / 2, color)
            }
            else -> Unit // UNKNOWN, UNDEFINED: the dash shows nothing
        }
    }
}

/** Filled arrowhead with its point at [tip], facing [a] radians (0 up, + clockwise). */
private fun DrawScope.head(tip: Offset, a: Double, color: Color) {
    val len = size.minDimension * .2f
    val half = .55
    fun at(angle: Double) = Offset(tip.x - (sin(angle) * len).toFloat(), tip.y + (cos(angle) * len).toFloat())
    drawPath(Path().apply {
        val l = at(a - half); val r = at(a + half)
        moveTo(tip.x + (sin(a) * len * .15f).toFloat(), tip.y - (cos(a) * len * .15f).toFloat())
        lineTo(l.x, l.y); lineTo(r.x, r.y); close()
    }, color)
}
