package dev.ktmdash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The eight swept petals of the Helianthus mark, drawn in a 220-unit box centred on 0,0. */
private fun DrawScope.petals(light: Color, dark: Color) {
    val a = Path().apply { moveTo(-10f, -37f); lineTo(-21f, -64f); lineTo(14f, -103f); lineTo(0f, -36f); close() }
    val b = Path().apply { moveTo(0f, -36f); lineTo(14f, -103f); lineTo(20f, -60f); lineTo(10f, -35f); close() }
    for (i in 0 until 8) rotate(i * 45f, Offset.Zero) { drawPath(a, light); drawPath(b, dark) }
}

private fun DrawScope.unitBox(block: DrawScope.() -> Unit) {
    val k = size.minDimension / 220f
    translate(size.width / 2, size.height / 2) { scale(k, k, Offset.Zero) { block() } }
}

@Composable
fun Logo(size: Dp = 30.dp) = Canvas(Modifier.size(size)) {
    unitBox {
        petals(C.Orange, Color(0xFFC24100))
        drawCircle(Color(0xFF151515), 28.5f, Offset.Zero)
        drawCircle(C.Orange, 28.5f, Offset.Zero, style = Stroke(3f))
        // Hub split on the diagonal: orange half, deep half.
        val r = Rect(-14f, -14f, 14f, 14f)
        drawArc(C.Orange, 135f, 180f, true, r.topLeft, r.size)        // top-left half
        drawArc(Color(0xFFC24100), -45f, 180f, true, r.topLeft, r.size) // bottom-right half
    }
}

/** Faint petals behind every screen, so the glass has something to refract. */
@Composable
fun PetalBackdrop(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize()) {
    Canvas(Modifier.align(Alignment.TopEnd).offset(x = 190.dp, y = (-150).dp).size(560.dp)) {
        unitBox { petals(C.Orange.copy(alpha = .38f), Color(0xFFA83800).copy(alpha = .38f)) }
    }
    Canvas(Modifier.align(Alignment.BottomStart).offset(x = (-170).dp, y = 60.dp).size(380.dp)) {
        rotate(18f) { unitBox { petals(C.Orange.copy(alpha = .22f), Color(0xFFA83800).copy(alpha = .22f)) } }
    }
}

/** 24-unit stroked icons from the canvas. */
object Icons {
    private fun icon(name: String, vararg d: String, width: Float = 2f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        for (p in d) addPath(PathParser().parsePathString(p).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
    }.build()

    val Home = icon("home", "M4 11l8-7 8 7v9H4z")
    val Navigate = icon("nav", "M12 3l7 18-7-4-7 4z")
    val Messages = icon("msg", "M4 5h16v11H9l-5 4z")
    val Buttons = icon("btn", "M7 8h10a4 4 0 0 1 0 8H7a4 4 0 0 1 0-8z", "M8 10v4M6 12h4")
    val Settings = icon("set", "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0",
        "M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M5.6 18.4l2.1-2.1M16.3 7.7l2.1-2.1")
    val Search = icon("search", "M18 11a7 7 0 1 1-14 0a7 7 0 1 1 14 0", "M20 20l-4-4", width = 2.2f)
    val Work = icon("work", "M6 7h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z", "M9 7V5h6v2")
    val Pin = icon("pin", "M12 21s-6-5.6-6-10a6 6 0 0 1 12 0c0 4.4-6 10-6 10z", "M14 11a2 2 0 1 1-4 0a2 2 0 1 1 4 0")
    val Expand = icon("expand", "M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5")
    val Collapse = icon("collapse", "M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5")
    val Locate = icon("locate", "M18 12a6 6 0 1 1-12 0a6 6 0 1 1 12 0", "M12 2v3M12 19v3M2 12h3M19 12h3")
    val Close = icon("close", "M6 6l12 12M18 6L6 18")
    val Info = icon("info", "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0", "M12 11v6M12 7.5v.01", width = 2.4f)
}

@Composable
fun Ico(v: ImageVector, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) =
    Icon(v, null, modifier.size(size), tint = tint)
