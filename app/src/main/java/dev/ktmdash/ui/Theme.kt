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

/** Colours from the locked canvas. */
object C {
    val Bg = Color(0xFF0B0B0C)
    val Text = Color(0xFFF4F4F5)
    val Soft = Color(0xFFD4D4D8)
    val Muted = Color(0xFFA1A1AA)
    val Faint = Color(0xFF71717A)
    val Icon = Color(0xFFC9CDD2)
    val Line = Color(0xFF26282C)
    val Field = Color(0xFF2E3034)
    val Orange = Color(0xFFFF6A00)
    val OrangeLight = Color(0xFFFF8E45)
    val OrangeDeep = Color(0xFFE85A00)
    val OrangeText = Color(0xFFFF8A3D)
    val OnOrange = Color(0xFF111214)
    val DashBlack = Color(0xFF050506)
    val Banner = Color(0xFFDDE1E5)
}

val Bricolage = FontFamily(Font(R.font.bricolage_bold, FontWeight.Bold), Font(R.font.bricolage_extrabold, FontWeight.ExtraBold))
val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)
/** Saira is one variable file; each weight is a setting on it. Used only for dash replicas. */
@OptIn(ExperimentalTextApi::class)
val Saira = FontFamily(listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { w ->
    Font(R.font.saira, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
})

object T {
    val Title = TextStyle(fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, letterSpacing = (-0.24).sp, color = C.Text)
    val Heading = TextStyle(fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.2).sp, color = C.Text)
    val Label = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = C.Muted)
    val Body = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = C.Text)
    val Sub = TextStyle(fontFamily = Barlow, fontSize = 12.sp, color = C.Muted)
    val Button = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = C.OnOrange)
}

/** True when Android's "Remove animations" is on: liquid motion becomes plain fades. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun HelianthusTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val reduced = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
}
