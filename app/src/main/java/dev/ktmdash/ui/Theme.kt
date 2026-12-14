package dev.ktmdash.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.ktmdash.R

/** Colours from the approved canvas (docs/design/v2). */
object C {
    /** Behind maps and the camera. */
    val Bg = Color(0xFF0E0F0F)
    val Text = Color(0xFFFFFFFF)
    val Soft = Color(0xFFDADDD8)
    val Muted = Color(0xFFC9CCC8)
    val Faint = Color(0xFFB4B8B2)
    val Orange = Color(0xFFD14A1F)
    val OrangeTop = Color(0xFFE2592B)
    val OrangeDeep = Color(0xFFC23F17)
    /** Routes, recording dot, and anything orange that must read on dark. */
    val Route = Color(0xFFF0683A)
    val OrangeText = Color(0xFFFFA27D)
    val Ink = Color(0xFF0E0F0F)
}

/** Each weight of a one-file variable font is a setting on it. */
@OptIn(ExperimentalTextApi::class)
private fun variable(id: Int, vararg weights: FontWeight) = FontFamily(weights.map { w ->
    Font(id, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
})

val Urbanist = variable(R.font.urbanist, FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)
/** Used only for dash replicas. */
val Saira = variable(R.font.saira, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

object T {
    private val base = TextStyle(fontFamily = Urbanist, color = C.Text, fontFeatureSettings = "tnum")
    /** Screen titles: a light word, then a bold one. */
    val Title = base.copy(fontWeight = FontWeight.Light, fontSize = 32.sp, letterSpacing = (-.02 * 32).sp)
    /** The one big line of a screen. */
    val Hero = base.copy(fontWeight = FontWeight.Light, fontSize = 56.sp, lineHeight = 56.sp, letterSpacing = (-.025 * 56).sp)
    val Heading = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
    val Label = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    val Body = base.copy(fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 21.sp)
    val Sub = base.copy(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp, color = C.Soft)
    val Button = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
}

/** True when Android's "Remove animations" is on: liquid motion becomes plain fades. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun HelianthusTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val reduced = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
}
