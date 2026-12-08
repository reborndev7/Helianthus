package dev.ktmdash.ui

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Liquid glass, adapted from the Paisaa app: a glass surface redraws the backdrop under it
 * through a lens shader (edge refraction, slight chromatic fringe, vibrancy), then adds a lit
 * top edge and a specular rim. Android 13+ gets the shader; Android 12 a frosted blur.
 */

val Ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Stable
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Put on what glass surfaces should refract. */
fun Modifier.backdropSource(b: Backdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;
uniform float band;

float sdf(float2 p) {
    float2 h = size * 0.5;
    float2 q = abs(p - h) - (h - radius);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

half4 main(float2 p) {
    float d = sdf(p);
    float e = 1.0;
    float2 n = normalize(float2(sdf(p + float2(e, 0)) - sdf(p - float2(e, 0)),
                                sdf(p + float2(0, e)) - sdf(p - float2(0, e))) + 1e-5);
    float t = clamp(1.0 + d / band, 0.0, 1.0);
    float2 off = n * depth * t * t * t;
    half3 col = half3(content.eval(p - off * 1.06).r, content.eval(p - off).g, content.eval(p - off * 0.94).b);
    half l = dot(col, half3(0.299, 0.587, 0.114));
    return half4(clamp(mix(half3(l), col, 1.3), 0.0, 1.0), 1.0);
}
"""

@Composable
private fun Lens(backdrop: Backdrop, corner: Dp, refraction: Dp, blur: Dp, modifier: Modifier) {
    var pos by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(LENS) else null }
    Canvas(
        modifier
            .onGloballyPositioned { pos = it.positionInRoot() }
            .graphicsLayer {
                clip = true
                shape = RoundedCornerShape(corner)
                if (size.width <= 0f) return@graphicsLayer
                val blurPx = with(density) { blur.toPx() }
                renderEffect = if (Build.VERSION.SDK_INT >= 33 && shader != null) lensEffect(
                    shader, size.width, size.height,
                    minOf(with(density) { corner.toPx() }, size.minDimension / 2),
                    with(density) { refraction.toPx() }, size.minDimension * 0.45f, blurPx,
                ).asComposeRenderEffect()
                else RenderEffect.createBlurEffect(40f, 40f, Shader.TileMode.CLAMP).asComposeRenderEffect()
            },
    ) {
        val o = pos - backdrop.origin
        translate(-o.x, -o.y) { drawLayer(backdrop.layer) }
    }
}

@RequiresApi(33)
private fun lensEffect(shader: RuntimeShader, w: Float, h: Float, radius: Float, depth: Float, band: Float, blur: Float): RenderEffect {
    shader.setFloatUniform("size", w, h)
    shader.setFloatUniform("radius", radius)
    shader.setFloatUniform("depth", depth)
    shader.setFloatUniform("band", band)
    val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
    return if (blur > 0.5f) RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)) else lens
}

/** A liquid glass slab: refracted backdrop, faint body, lit top edge, specular rim, then [content]. */
@Composable
fun Glass(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    corner: Dp = 18.dp,
    refraction: Dp = 12.dp,
    blur: Dp = 14.dp,
    body: Color = Color(0xFF151618).copy(alpha = 0.28f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.clip(RoundedCornerShape(corner))) {
        Lens(backdrop, corner, refraction, blur, Modifier.matchParentSize())
        Canvas(Modifier.matchParentSize()) {
            val r = minOf(corner.toPx(), size.minDimension / 2)
            val cr = CornerRadius(r)
            drawRoundRect(body, cornerRadius = cr)
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .09f), Color.White.copy(alpha = .025f))), cornerRadius = cr)
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .10f), Color.Transparent), 0f, size.height * .5f), cornerRadius = cr)
            val w = 1.dp.toPx()
            drawRoundRect(
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = .40f), Color.White.copy(alpha = .07f), Color.White.copy(alpha = .16f)),
                    Offset.Zero, Offset(size.width, size.height),
                ),
                topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                cornerRadius = CornerRadius(r - w / 2), style = Stroke(w),
            )
        }
        content()
    }
}

/** Glass card holding a column of rows. */
@Composable
fun GlassColumn(backdrop: Backdrop, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Glass(backdrop, modifier.fillMaxWidth()) { Column(content = content) }

/**
 * Press feedback on every tappable surface: the element dips, a highlight fills it and a
 * warm glow swells from the touch point, with a light haptic tick on click. The pressed look
 * holds for at least [MIN_PRESS_MS], so a quick tap inside a scrolling screen (where Android
 * reports the press late) is still visible. [tint] is the highlight colour: light on glass,
 * dark on orange. Reduced motion skips the dip and keeps the fade.
 */
fun Modifier.liquidPress(
    enabled: Boolean = true,
    role: Role = Role.Button,
    tint: Color = Color.White,
    corner: Dp = 0.dp,
    onClick: () -> Unit,
): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    val press = remember { Animatable(0f) } // 0 at rest, 1 fully pressed
    val glow = remember { Animatable(0f) }
    var at by remember { mutableStateOf(Offset.Unspecified) }
    var downAt by remember { mutableLongStateOf(0L) }

    fun release() = scope.launch {
        delay((MIN_PRESS_MS - (SystemClock.uptimeMillis() - downAt)).coerceAtLeast(0L))
        launch { press.animateTo(0f, tween(220, easing = Ease)) }
        glow.animateTo(0f, tween(420))
    }
    LaunchedEffect(source) {
        source.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> {
                    at = i.pressPosition; downAt = SystemClock.uptimeMillis()
                    launch { press.animateTo(1f, tween(90)) }
                    launch { glow.snapTo(.35f); glow.animateTo(1f, tween(if (reduced) 120 else 300, easing = Ease)) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> release()
            }
        }
    }
    val scale = if (reduced) 1f else 1f - .035f * press.value
    this
        .scale(scale)
        .drawWithContent {
            drawContent()
            val p = press.value
            val cr = CornerRadius(corner.toPx())
            if (p > 0f) drawRoundRect(tint.copy(alpha = .14f * p), cornerRadius = cr)
            val g = glow.value
            if (g > 0f && at != Offset.Unspecified) {
                val radius = (size.maxDimension * 1.15f * (if (reduced) 1f else g)).coerceAtLeast(1f)
                clipRect {
                    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .28f * g), Color.Transparent), at, radius), radius, at)
                }
            }
        }
        .clickable(source, null, enabled = enabled, role = role) {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            // No press seen (a tap the system reported only at release): flash it anyway.
            if (press.value == 0f && !press.isRunning) scope.launch {
                downAt = SystemClock.uptimeMillis(); press.animateTo(1f, tween(90)); release()
            }
            onClick()
        }
}

/** Shortest time a tap shows as pressed, so the rider sees it registered. */
private const val MIN_PRESS_MS = 140L

/** Primary orange glass button. */
@Composable
fun OrangeButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .liquidPress(enabled, tint = Color(0xFF3A1200), corner = 16.dp, onClick = onClick)
            .orangeGlass(16.dp, if (enabled) 1f else .45f)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (leading == null) androidx.compose.foundation.layout.Arrangement.Center else androidx.compose.foundation.layout.Arrangement.Start,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
        Text(text, style = T.Button)
    }
}

/** The canvas's .glass-accent fill: lit orange slab with a dark lower edge. */
fun Modifier.orangeGlass(corner: Dp, alpha: Float = 1f): Modifier = drawWithContent {
    val cr = CornerRadius(corner.toPx())
    drawRoundRect(Brush.verticalGradient(0f to C.OrangeLight, .52f to C.Orange, 1f to C.OrangeDeep), cornerRadius = cr, alpha = alpha)
    drawRoundRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x59822300)), size.height * .7f, size.height), cornerRadius = cr, alpha = alpha)
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .5f), Color.Transparent), 0f, 2.dp.toPx()), cornerRadius = cr, alpha = alpha)
    drawRoundRect(Color(0x73FFBE96), cornerRadius = cr, style = Stroke(1.dp.toPx()), alpha = alpha)
    drawContent()
}

/** One row inside a glass card: title, optional subtitle, trailing slot, hairline below. */
@Composable
fun GlassRow(
    title: String,
    sub: String? = null,
    last: Boolean = false,
    minHeight: Dp = 58.dp,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .then(if (onClick != null) Modifier.liquidPress(onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) { leading(); Spacer(Modifier.width(14.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = T.Body)
                if (sub != null) Text(sub, style = T.Sub)
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
        if (!last) Hairline(Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) =
    Canvas(modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp)) { drawRect(C.Line) }

/** Orange checkbox, 22dp drawn inside a 44dp target. */
@Composable
fun Check(checked: Boolean, onChange: (Boolean) -> Unit) {
    val reduced = LocalReducedMotion.current
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed && !reduced) .82f else 1f, tween(180, easing = Ease), label = "check")
    val fill by animateFloatAsState(if (checked) 1f else 0f, tween(180), label = "fill")
    Box(
        Modifier.size(44.dp).clickable(source, null, role = Role.Checkbox) { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp).scale(s)) {
            val cr = CornerRadius(4.dp.toPx())
            drawRoundRect(C.Orange.copy(alpha = fill), cornerRadius = cr)
            if (fill < 1f) drawRoundRect(C.Muted.copy(alpha = 1f - fill), cornerRadius = cr, style = Stroke(1.6.dp.toPx()))
            if (fill > 0f) drawPath(
                Path().apply { moveTo(size.width * .24f, size.height * .52f); lineTo(size.width * .43f, size.height * .7f); lineTo(size.width * .77f, size.height * .32f) },
                C.OnOrange.copy(alpha = fill), style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** A row with a checkbox; the whole row toggles. */
@Composable
fun CheckRow(title: String, sub: String?, checked: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) =
    GlassRow(title, sub, last, onClick = { onChange(!checked) }) { Check(checked, onChange) }

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) = Text(text, style = T.Label, modifier = modifier.padding(bottom = 8.dp))

@Composable
fun Chevron() = Text("›", style = T.Body.copy(color = C.Muted, fontSize = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp)))

@Composable
fun Fill(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize(), content = content)
