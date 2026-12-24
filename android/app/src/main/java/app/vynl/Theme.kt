package app.vynl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class VColors(
    val light: Boolean,
    val bg: Color,
    val fg: Color,
    val secondary: Color,
    val accent: Color,
    val sep: Color,
    val glass: Color,
    val hair: Color,
    val layer: Color,
    val field: Color,
    val active: Color,
)

val VDark = VColors(
    light = false,
    bg = Color(0xFF000000),
    fg = Color(0xFFFFFFFF),
    secondary = Color(0xFFAAAAB0),
    accent = Color(0xFFFF3855),
    sep = Color(0x28FFFFFF),
    glass = Color(0xC9242426),
    hair = Color(0x3BFFFFFF),
    layer = Color(0xFF1C1C1E),
    field = Color(0xFF29292C),
    active = Color(0x20FFFFFF),
)

val VLight = VColors(
    light = true,
    bg = Color(0xFFFFFFFF),
    fg = Color(0xFF080808),
    secondary = Color(0xFF69696F),
    accent = Color(0xFFD90E37),
    sep = Color(0x2E3C3C43),
    glass = Color(0xD4FFFFFF),
    hair = Color(0xCCFFFFFF),
    layer = Color(0xFFF2F2F7),
    field = Color(0xFFE8E8ED),
    active = Color(0x1214141D),
)

val LocalVColors = staticCompositionLocalOf { VDark }
val LocalVEdge = compositionLocalOf { 18.dp }

val VFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold),
)

@Composable
fun vcolors() = LocalVColors.current

@Composable
fun VynlTheme(light: Boolean, content: @Composable () -> Unit) {
    val colors = if (light) VLight else VDark
    CompositionLocalProvider(
        LocalVColors provides colors,
        LocalIndication provides ripple(color = colors.fg),
        LocalContentColor provides colors.fg,
        LocalTextStyle provides TextStyle(
            color = colors.fg,
            fontSize = 16.sp,
            lineHeight = 19.5.sp,
            letterSpacing = (-0.36).sp,
            fontFamily = VFontFamily,
        ),
    ) { content() }
}

@Composable
fun VText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 16.sp,
    weight: Int = 400,
    color: Color = LocalVColors.current.fg,
    letterSpacing: TextUnit = (-0.36).sp,
    lineHeight: TextUnit? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
    softWrap: Boolean = true,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = size,
        fontFamily = VFontFamily,
        fontWeight = FontWeight(weight),
        letterSpacing = letterSpacing,
        lineHeight = lineHeight ?: (size * 1.22f),
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign,
        softWrap = softWrap,
    )
}

@Composable
fun edge(): Dp = LocalVEdge.current

@Composable
fun h1Size(): TextUnit = (LocalConfiguration.current.screenWidthDp * 0.087f).coerceIn(32f, 35f).sp

@Composable
fun h2Size(): TextUnit = (LocalConfiguration.current.screenWidthDp * 0.0565f).coerceIn(21f, 24f).sp

fun Modifier.glass(colors: VColors, radius: Dp = 100.dp): Modifier = glass(colors, RoundedCornerShape(radius))

fun Modifier.glass(colors: VColors, shape: Shape): Modifier = this
    .shadow(11.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.20f), spotColor = Color.Black.copy(alpha = 0.18f))
    .clip(shape)
    .background(
        Brush.linearGradient(
            0f to Color(0x0DFFFFFF),
            0.48f to Color(0x00FFFFFF),
            1f to Color(0x08FFFFFF),
        ),
    )
    .background(colors.glass)
    .border(BorderStroke(0.6.dp, colors.hair), shape)

@Composable
fun Capsule(colors: VColors = vcolors(), content: @Composable () -> Unit) {
    Box(Modifier.glass(colors, 100.dp), content = { content() })
}

fun coverShape(radius: Dp): Shape = RoundedCornerShape(radius)
