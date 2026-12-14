package dev.ktmdash.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The pieces every screen is built from, as drawn on the approved canvas (docs/design/v2):
 * four surfaces, round buttons with a partial rim, pills, switches, rows and cards.
 */

// ---------------------------------------------------------------- Surfaces

/** A lit slab: [top] to [bottom] on the diagonal, a bright top edge, a faint rim. */
private fun Modifier.slab(corner: Dp, top: Color, bottom: Color, edge: Float, rim: Float) = drawBehind {
    val r = minOf(corner.toPx(), size.minDimension / 2)
    drawRoundRect(Brush.linearGradient(listOf(top, bottom), Offset(size.width * .3f, 0f), Offset(size.width * .7f, size.height)), cornerRadius = CornerRadius(r))
    val w = 1.dp.toPx()
    drawRoundRect(Brush.verticalGradient(0f to Color.White.copy(alpha = edge), .35f to Color.White.copy(alpha = rim), 1f to Color.White.copy(alpha = rim)),
        Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(r - w / 2), style = Stroke(w))
}

/** Pale glass on the mist. */
fun Modifier.paleGlass(corner: Dp) = slab(corner, Color.White.copy(alpha = .20f), Color.White.copy(alpha = .07f), .38f, .10f)
/** Smoked glass: the usual card, and anything over a map or a photo. */
fun Modifier.darkGlass(corner: Dp) = slab(corner, Color(0xC2404344), Color(0xD6161819), .22f, .06f)
/** Smoked glass that nothing shows through: over a moving map. */
fun Modifier.solidGlass(corner: Dp) = slab(corner, Color(0xF5363939), Color(0xFA141616), .24f, .06f)
/** The one warm surface. */
fun Modifier.orangeGlass(corner: Dp, alpha: Float = 1f) =
    slab(corner, C.OrangeTop.copy(alpha = alpha), C.OrangeDeep.copy(alpha = alpha), .42f * alpha, .08f * alpha)
/** A quiet fill inside a card. */
fun Modifier.inset(corner: Dp) = slab(corner, Color.White.copy(alpha = .13f), Color.White.copy(alpha = .10f), .20f, .04f)
fun Modifier.white(corner: Dp) = drawBehind { drawRoundRect(Color.White, cornerRadius = CornerRadius(minOf(corner.toPx(), size.minDimension / 2))) }

/** A panel that rises from the bottom of a map. */
fun Modifier.sheet(corner: Dp = 38.dp) = clip(RoundedCornerShape(topStart = corner, topEnd = corner)).drawBehind {
    val r = corner.toPx()
    val tall = Size(size.width, size.height + r) // its lower corners fall off the screen
    drawRoundRect(Brush.verticalGradient(0f to Color(0xF0303334), .52f to Color(0xFA0E0F0F), 1f to C.Bg), size = tall, cornerRadius = CornerRadius(r))
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .24f), Color.Transparent), 0f, r * 1.5f), size = tall,
        cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()))
}

/** Scrolled content fades out just under the status bar instead of running behind the clock. Goes before the scroll. */
fun Modifier.fadeUnderStatusBar() = composed {
    val bar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = bar * .6f, endY = bar + 8.dp.toPx()), size = Size(size.width, bar + 8.dp.toPx()), blendMode = BlendMode.DstIn)
    }
}

/** Taps on a panel stay on it, not on the map or the dimmed screen behind. */
fun Modifier.blockTaps() = pointerInput(Unit) { detectTapGestures { } }

// ---------------------------------------------------------------- Text

/** "Your **dash**": a light word and a bold one. */
fun twoTone(light: String, bold: String) = buildAnnotatedString {
    append(light)
    if (light.isNotEmpty() && bold.isNotEmpty()) append(" ")
    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
}

/** A screen's title row, with Back when it was opened from another screen. */
@Composable
fun TitleBar(light: String, bold: String, onBack: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (onBack != null) RoundButton(Icons.Back, "Back", onClick = onBack)
    Text(twoTone(light, bold), style = T.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
    trailing()
}

@Composable
fun CardTitle(text: String) = Text(text, style = T.Label, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 6.dp).semantics { heading() })

@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(text, style = T.Sub.copy(color = C.Muted), modifier = modifier.padding(horizontal = 4.dp))

// ---------------------------------------------------------------- Buttons

/** Round button with two short arcs of light on its rim. */
@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 48.dp, dark: Boolean = false, hot: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.size(size).alpha(if (enabled) 1f else .4f).liquidPress(enabled, corner = size / 2, onClick = onClick)
        .then(if (hot) Modifier.orangeGlass(size / 2) else if (dark) Modifier.solidGlass(size / 2) else Modifier.paleGlass(size / 2))
        .drawBehind {
            val s = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round)
            val i = 2.5.dp.toPx()
            val box = Size(this.size.width - 2 * i, this.size.height - 2 * i)
            drawArc(Color.White.copy(alpha = .85f), 215f, 108f, false, Offset(i, i), box, style = s)
            drawArc(Color.White.copy(alpha = .5f), 42f, 100f, false, Offset(i, i), box, style = s)
        }
        .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { Ico(icon, C.Text, size * .46f) }

/** The main action of a screen. */
@Composable
fun OrangeButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, height: Dp = 60.dp, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = height).liquidPress(enabled, tint = Color(0xFF3A1200), corner = height / 2, onClick = onClick)
        .orangeGlass(height / 2, if (enabled) 1f else .4f).padding(horizontal = 18.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
) {
    icon?.let { Ico(it, C.Text, 24.dp) }
    Text(text, style = T.Button.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A second action, next to or under the orange one. */
@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = 54.dp, onClick: () -> Unit) = Box(
    modifier.heightIn(min = height).alpha(if (enabled) 1f else .4f).liquidPress(enabled, corner = height / 2, onClick = onClick).inset(height / 2)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = T.Button.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }

/** White on orange or on glass: the loudest small button. */
@Composable
fun WhiteButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = 52.dp, onClick: () -> Unit) = Box(
    modifier.heightIn(min = height).alpha(if (enabled) 1f else .5f).liquidPress(enabled, tint = Color.Black, corner = height / 2, onClick = onClick).white(height / 2)
        .padding(horizontal = 22.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = T.Button.copy(color = C.Ink), maxLines = 1) }

/** A choice or a shortcut; white when it is the chosen one. */
@Composable
fun Pill(text: String, on: Boolean = false, modifier: Modifier = Modifier, icon: ImageVector? = null, dark: Boolean = false, hot: Boolean = false,
    enabled: Boolean = true, role: Role = Role.Button, height: Dp = 46.dp, onClick: () -> Unit) = Row(
    modifier.heightIn(min = height).alpha(if (enabled) 1f else .45f).liquidPress(enabled, role, if (on) Color.Black else Color.White, height / 2, onClick)
        .then(when { on -> Modifier.white(height / 2); hot -> Modifier.orangeGlass(height / 2); dark -> Modifier.solidGlass(height / 2); else -> Modifier.inset(height / 2) })
        .then(if (role == Role.Button) Modifier else Modifier.semantics { selected = on })
        .padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
) {
    val c = if (on) C.Ink else C.Text
    icon?.let { Ico(it, c, 20.dp) }
    Text(text, style = T.Body.copy(fontSize = 15.sp, color = c), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ---------------------------------------------------------------- Cards and rows

@Composable
fun Card(modifier: Modifier = Modifier, pale: Boolean = false, gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().then(if (pale) Modifier.paleGlass(30.dp) else Modifier.darkGlass(30.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(gap), content = content,
)

/** A round badge in front of a row: orange for the one that matters, quiet otherwise. */
@Composable
fun Badge(icon: ImageVector, hot: Boolean = false, size: Dp = 42.dp) =
    Box(Modifier.size(size).then(if (hot) Modifier.orangeGlass(size / 2) else Modifier.inset(size / 2)), contentAlignment = Alignment.Center) { Ico(icon, C.Text, size * .48f) }

/** One thing to open or read: badge, title, a line under it, and whatever sits at the end. */
@Composable
fun LineRow(icon: ImageVector?, title: String, sub: String? = null, hot: Boolean = false, value: String? = null, chevron: Boolean = false,
    minHeight: Dp = 64.dp, leading: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().heightIn(min = minHeight).then(if (onClick != null) Modifier.liquidPress(corner = 20.dp, onClick = onClick) else Modifier)
        .padding(vertical = 6.dp, horizontal = if (icon == null && leading == null) 4.dp else 0.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
) {
    if (leading != null) leading() else icon?.let { Badge(it, hot) }
    Column(Modifier.weight(1f)) {
        Text(title, style = T.Body)
        if (!sub.isNullOrEmpty()) Text(sub, style = T.Sub)
    }
    value?.let { Text(it, style = T.Body.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp)) }
    trailing?.invoke()
    if (chevron) Ico(Icons.Right, C.Text, 18.dp)
}

/** The switch itself; the row around it takes the tap. */
@Composable
fun Switch(on: Boolean) {
    val reduced = LocalReducedMotion.current
    val p by animateFloatAsState(if (on) 1f else 0f, tween(if (reduced) 0 else 220, easing = Ease), label = "switch")
    Canvas(Modifier.size(52.dp, 30.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.copy(alpha = .22f), cornerRadius = r)
        drawRoundRect(C.Orange.copy(alpha = p), cornerRadius = r)
        val k = 12.dp.toPx()
        drawCircle(Color.White, k, Offset(15.dp.toPx() + 22.dp.toPx() * p, size.height / 2))
    }
}

/** A setting that is on or off; the whole row switches it. */
@Composable
fun SwitchRow(title: String, sub: String?, on: Boolean, minHeight: Dp = 62.dp, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = minHeight).liquidPress(role = Role.Switch, corner = 20.dp) { onChange(!on) }
        .semantics { toggleableState = if (on) ToggleableState.On else ToggleableState.Off }.padding(horizontal = 4.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = T.Body)
        if (!sub.isNullOrEmpty()) Text(sub, style = T.Sub)
    }
    Switch(on)
}

/** A one-line text field in a soft pill. */
@Composable
fun Field(value: String, placeholder: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 54.dp).inset(27.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart,
) {
    if (value.isEmpty()) Text(placeholder, style = T.Body.copy(color = C.Muted, fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
    BasicTextField(value, onChange, singleLine = true, textStyle = T.Body, cursorBrush = SolidColor(C.Route),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder })
}

/** A square of one fact: badge on top, the number, what it means. */
@Composable
fun StatTile(icon: ImageVector, value: String, unit: String, meaning: String, modifier: Modifier = Modifier, hot: Boolean = false) = Column(
    modifier.heightIn(min = 148.dp).then(if (hot) Modifier.orangeGlass(26.dp) else Modifier.inset(26.dp)).padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
    verticalArrangement = Arrangement.SpaceBetween,
) {
    Badge(icon, size = 40.dp)
    Spacer(Modifier.size(14.dp))
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = T.Body.copy(fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.Normal), maxLines = 1)
            if (unit.isNotEmpty()) { Spacer(Modifier.width(4.dp)); Text(unit, style = T.Sub.copy(fontSize = 16.sp), modifier = Modifier.padding(bottom = 4.dp)) }
        }
        Text(meaning, style = T.Sub.copy(color = if (hot) C.Text else C.Muted))
    }
}
