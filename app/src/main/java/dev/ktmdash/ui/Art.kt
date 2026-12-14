package dev.ktmdash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import dev.ktmdash.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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

/** The soft sage and taupe evening behind every screen that isn't a map. */
@Composable
fun Mist(modifier: Modifier = Modifier) = Canvas(modifier.fillMaxSize()) {
    drawRect(Brush.verticalGradient(0f to Color(0xFF545C53), .26f to Color(0xFF69685F), .55f to Color(0xFF5F685F), 1f to Color(0xFF474E48)))
    val w = size.width
    // Wide soft lights: warm top left, cool right, dark floor under the tab bar.
    fun light(c: Color, x: Float, y: Float, r: Float) = drawCircle(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), Offset(x, y), r), r, Offset(x, y))
    light(Color(0xFFA58F76).copy(alpha = .5f), w * .23f, size.height * .1f, w * .8f)
    light(Color(0xFFA3AD9F).copy(alpha = .3f), w * .9f, size.height * .46f, w * .75f)
    drawRect(Brush.verticalGradient(listOf(Color(0x0020251F), Color(0xB320251F)), size.height * .74f, size.height))
}

/** The rider's bike, cut out of its photo, standing on a soft shadow. Its height follows the width. */
@Composable
fun Duke(width: Dp, modifier: Modifier = Modifier) = Box(
    // Larger than its parent on purpose: the hero runs off the edge of the screen.
    modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(width, width * (1009f / 1450f)),
) {
    Canvas(Modifier.matchParentSize()) {
        val c = Offset(size.width * .47f, size.height * .925f)
        scale(1f, .16f, c) {
            drawCircle(Brush.radialGradient(0f to Color(0xB312150F), .6f to Color(0x8012150F), 1f to Color(0x0012150F), center = c, radius = size.width * .5f), size.width * .5f, c)
        }
    }
    Image(painterResource(R.drawable.duke), "Your bike", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
}

/** 24-unit stroked icons from the canvas. */
object Icons {
    private fun icon(name: String, vararg d: String, width: Float = 1.6f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        for (p in d) addPath(PathParser().parsePathString(p).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
    }.build()

    val Home = icon("home", "M4 11l8-7 8 7v9h-5v-6H9v6H4z")
    val Navigate = icon("nav", "M20 4L4 11l7 2 2 7z")
    val Vlog = icon("vlog", "M3 7h12v10H3zM15 11l6-3v8l-6-3")
    val Dash = icon("dash", "M4 18a9 9 0 1 1 16 0M12 14l4-5")
    val Settings = icon("gear", "M4 7h9M17 7h3M4 17h3M11 17h9M15 4.500v5M9 14.500v5")
    val Rides = icon("rides", "M6 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4M18 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4M8 18h7a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h7")
    val Share = icon("share", "M17 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6M6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6M17 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6M8.600 10.500l5.800-4M8.600 13.500l5.800 4")
    val Arrow = icon("arrow", "M7 17L17 7M9 7h8v8")
    val Back = icon("back", "M15 5l-7 7 7 7")
    val Right = icon("right", "M9 5l7 7-7 7")
    val Flip = icon("flip", "M4 9a8 8 0 0 1 15-1M20 4v5h-5M20 15a8 8 0 0 1-15 1M4 20v-5h5")
    val Photo = icon("cam", "M4 8h4l2-3h4l2 3h4v11H4zM12 16.500a3.500 3.500 0 1 0 0-7 3.500 3.500 0 0 0 0 7")
    val Messages = icon("msg", "M4 5h16v11H10l-5 4v-4H4z")
    val Buttons = icon("btn", "M8 8h8a4 4 0 0 1 0 8H8a4 4 0 0 1 0-8M8 12h.01")
    val Close = icon("close", "M6 6l12 12M18 6L6 18")
    val Mic = icon("mic", "M12 4a3 3 0 0 0-3 3v4a3 3 0 0 0 6 0V7a3 3 0 0 0-3-3M6 11a6 6 0 0 0 12 0M12 17v3")
    val Pin = icon("pin", "M12 21s7-6 7-11a7 7 0 0 0-14 0c0 5 7 11 7 11M12 12.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5")
    val Bolt = icon("bolt", "M13 3L5 14h6l-1 7 8-11h-6z")
    val Stop = icon("stop", "M8 4h8l4 4v8l-4 4H8l-4-4V8zM9 12h6")
    val Brake = icon("brake", "M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16M12 8v5M12 16h.01")
    val Hill = icon("hill", "M3 19l6-10 4 6 3-4 5 8z")
    val Clock = icon("clock", "M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16M12 8v4l3 2")
    val Top = icon("top", "M5 19V9M12 19V5M19 19v-7")
    val Lean = icon("lean", "M3 17a9 9 0 0 1 18 0M12 17l5-7M12 17h.01")
    val Work = icon("work", "M4 8h16v11H4zM9 8V5h6v3")
    val Locate = icon("locate", "M12 3v3M12 18v3M3 12h3M18 12h3M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10")
    val Search = icon("search", "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14M16 16l5 5")
    val Trash = icon("trash", "M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13M10.500 11v5M13.500 11v5")
    val Voice = icon("voice", "M4 10v4h4l5 4V6L8 10zM16.500 9a4 4 0 0 1 0 6M19 6.500a8 8 0 0 1 0 11")
    val Expand = icon("expand", "M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5")
    val Steady = icon("steady", "M4 12h3M17 12h3M8 8h8v8H8zM12 3v2M12 19v2")
    val List = icon("list", "M4 7h3M4 12h3M4 17h3M11 7h9M11 12h9M11 17h9")
    val Phone = icon("phone", "M6 4h4l1.500 4.500L9 10a11 11 0 0 0 5 5l1.500-2.500L20 14v4a2 2 0 0 1-2 2A14 14 0 0 1 4 6a2 2 0 0 1 2-2")
    val Bell = icon("bell", "M6 17V11a6 6 0 0 1 12 0v6M4 17h16M10 20h4")
    val Update = icon("update", "M12 4v11M7 11l5 5 5-5M5 20h14")
    val Road = icon("road", "M8 4L5 20M16 4l3 16M12 5v3M12 11v3M12 17v3")
    val Name = icon("name", "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8M4 20a8 8 0 0 1 16 0")
    val Power = icon("power", "M12 4v8M7 7a7 7 0 1 0 10 0")
    val Log = icon("text", "M5 6h14M12 6v13")
    val Lock = icon("lock", "M6 11h12v9H6zM9 11V8a3 3 0 0 1 6 0v3")
    val Bike = icon("bike", "M6 18a3 3 0 1 0 0-6 3 3 0 0 0 0 6M18 18a3 3 0 1 0 0-6 3 3 0 0 0 0 6M6 15l3-5h6l3 5M9 10l5 5M15 10l-1-3h-2")
    val Collapse = icon("collapse", "M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5")
    val Mute = icon("mute", "M4 10v4h4l5 4V6L8 10zM16.500 9.500l5 5M21.500 9.500l-5 5")
}

@Composable
fun Ico(v: ImageVector, tint: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) =
    Icon(v, null, modifier.size(size), tint = tint)
