package com.lokal.music.nativeapp.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.R
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.lokal.music.nativeapp.model.LokalThemeId
import com.lokal.music.nativeapp.model.RenderingBudget
import kotlin.math.abs

/** 1:1 Typography families matching AI Studio `index.css` */
/**
 * Cal Sans ships as a variable font (wght 400-700, opsz 8-45). Each weight is bound to a real
 * variation instead of the same static face, so Medium/SemiBold/Bold are drawn by the font
 * (not synthesised), and the optical size is set for display use as the Flutter app does.
 */
@OptIn(ExperimentalTextApi::class)
private fun calSans(weight: FontWeight) = Font(
    resId = R.font.cal_sans,
    weight = weight,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight.weight),
        FontVariation.Setting("opsz", 28f)
    )
)

val CalSansFontFamily = FontFamily(
    calSans(FontWeight.Normal),
    calSans(FontWeight.Medium),
    calSans(FontWeight.SemiBold),
    calSans(FontWeight.Bold)
)

val DMMonoFontFamily = FontFamily(
    Font(R.font.dm_mono_regular, FontWeight.Normal),
    Font(R.font.dm_mono_medium, FontWeight.Medium),
    Font(R.font.dm_mono_medium, FontWeight.SemiBold)
)

/**
 * Strict 4 dp / 8 dp spacing scale (Microsoft Fluent 2 / Atlassian / IBM Carbon rhythm,
 * Apple HIG layout hierarchy, Material 3 responsive insets). Never mix off-grid spacing values.
 */
object LokalSpace {
    val Xxs = 4.dp
    val Xs = 8.dp
    val Sm = 12.dp
    val Md = 16.dp
    val Lg = 20.dp
    val Xl = 24.dp
    val Xxl = 32.dp
    val Xxxl = 48.dp

    // Layout tokens
    val ScreenHorizontal = 16.dp
    val ScreenHorizontalTablet = 24.dp
    val CardPadding = 16.dp
    val SectionGap = 24.dp
    val ItemGap = 12.dp
    val DockBottomInset = 176.dp
    val TouchTarget = 48.dp
    val HeaderHeight = 48.dp
    val MaxContentWidth = 960.dp
}

/**
 * Semantic Apple HIG-based typography scale (with explicit lineHeight, weight, letterSpacing).
 * Replaces ad-hoc raw `.sp` literals across screens while preserving Dynamic Type scaling.
 */
object LokalTypography {
    val LargeTitle = TextStyle(fontFamily = CalSansFontFamily, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
    val Title1 = TextStyle(fontFamily = CalSansFontFamily, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
    val Title2 = TextStyle(fontFamily = CalSansFontFamily, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val Title3 = TextStyle(fontFamily = CalSansFontFamily, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val Headline = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val Body = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    val Subheadline = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val Footnote = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)
    val Caption = TextStyle(fontFamily = DMMonoFontFamily, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
    val Micro = TextStyle(fontFamily = DMMonoFontFamily, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp, fontFeatureSettings = "tnum")
}

/**
 * Single responsive window size class (Material 3 / Apple HIG / Ant 24-col inspired breakpoints).
 * Screens consume this instead of inventing conflicting local `screenWidthDp` checks.
 */
enum class LokalSizeClass { COMPACT, MEDIUM, EXPANDED }

data class LokalWindowSpec(
    val sizeClass: LokalSizeClass = LokalSizeClass.COMPACT,
    val isTablet: Boolean = false,
    val screenHorizontal: Dp = LokalSpace.ScreenHorizontal,
    val gridColumns: Int = 2,
    val maxContentWidth: Dp = LokalSpace.MaxContentWidth
) {
    companion object {
        fun fromWidthDp(widthDp: Int): LokalWindowSpec = when {
            widthDp >= 840 -> LokalWindowSpec(LokalSizeClass.EXPANDED, true, LokalSpace.ScreenHorizontalTablet, 4)
            widthDp >= 600 -> LokalWindowSpec(LokalSizeClass.MEDIUM, true, LokalSpace.ScreenHorizontalTablet, 3)
            else -> LokalWindowSpec(LokalSizeClass.COMPACT, false, LokalSpace.ScreenHorizontal, 2)
        }
    }
}

val LocalLokalWindowSpec = staticCompositionLocalOf { LokalWindowSpec() }

/**
 * One type scale for the whole app. Screens reference these instead of raw sp literals so a
 * size change happens in one place. (Line height stays with the call site / theme styles.)
 */
object LokalType {
    val Micro = 10.sp
    val Caption = 11.sp
    val Small = 12.sp
    val Body = 13.sp
    val BodyLarge = 14.sp
    val Title = 16.sp
    val TitleLarge = 18.sp
    val Heading = 20.sp
    val Display = 24.sp
    val DisplayLarge = 28.sp
    val Hero = 32.sp
}

/** One corner-radius scale (strict 4 dp steps). */
object LokalRadius {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 20.dp
    val Xxl = 24.dp
    val Sheet = 28.dp
}

/** 1:1 Motion curves from AI Studio `index.css` */
val LokalSpringEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
val CoverFlowEasing = CubicBezierEasing(0.19f, 1.0f, 0.22f, 1.0f)

data class LokalPalette(
    val themeId: LokalThemeId = LokalThemeId.DARK,
    val isLight: Boolean = false,
    val obsidianBg: Color = Color(0xFF0A0A0A),
    val surfaceCard: Color = Color(0xFF111111),
    val surfaceElevated: Color = Color(0xFF181818),
    val surface3: Color = Color(0xFF202020),
    val border: Color = Color(0xFF242426),
    val border2: Color = Color(0xFF333338),
    val glassBg: Color = Color(0xA3121214),
    val glassBgStrong: Color = Color(0xCC101012),
    val glassRim: Color = Color(0x21FFFFFF),
    val glassRimInner: Color = Color(0x12FFFFFF),
    val cardBorderTop: Color = Color(0xFF242426),
    val cardBorderBottom: Color = Color(0x14FFFFFF),
    val textPrimary: Color = Color(0xFFEDEDED),
    val textSecondary: Color = Color(0xFF8C8C93),
    val textMuted: Color = Color(0xFF5A5A60),
    val accent: Color = Color(0xFFE8FF57),
    val onAccent: Color = Color(0xFF080809),
    val secondaryAccent: Color = Color(0xFF7C6AFF),
    val hiResGold: Color = Color(0xFFFFD166),
    val losslessCyan: Color = Color(0xFF57FFD4),
    val danger: Color = Color(0xFFFF5757),
    val warning: Color = Color(0xFFFF9F43),
    val success: Color = Color(0xFF38D996),
    val renderingBudget: RenderingBudget = RenderingBudget.FULL
)

val LocalLokalPalette = staticCompositionLocalOf { LokalPalette() }
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Deterministic rich ambient accent color computed from a track/album seed string.
 */
fun ambientColorForSeed(seed: String?, fallback: Color): Color {
    if (seed.isNullOrBlank()) return fallback
    var hash = 2166136261L
    for (ch in seed) {
        hash = (hash xor ch.code.toLong()) * 16777619L
    }
    val hue = (abs(hash) % 360L).toFloat()
    val sat = 0.72f
    val lightness = 0.50f
    return Color.hsl(hue, sat, lightness)
}

@Composable
fun LokalNativeTheme(
    themeId: LokalThemeId = LokalThemeId.DARK,
    accentHex: Long = themeId.defaultAccentHex,
    renderingBudget: RenderingBudget = RenderingBudget.FULL,
    content: @Composable () -> Unit
) {
    val accentColor = Color(accentHex)
    val onAccent = if (accentColor.luminance() > 0.45f) Color(0xFF080809) else Color(0xFFFFFFFF)
    val isLight = themeId.isLight

    val palette = LokalPalette(
        themeId = themeId,
        isLight = isLight,
        obsidianBg = Color(themeId.bgHex),
        surfaceCard = Color(themeId.surfaceHex),
        surfaceElevated = Color(themeId.surface2Hex),
        surface3 = Color(themeId.surface3Hex),
        border = Color(themeId.borderHex),
        border2 = Color(themeId.border2Hex),
        glassBg = if (isLight) Color(0x52FFFFFF) else Color(0x40121216),
        glassBgStrong = if (isLight) Color(0x70FFFFFF) else Color(0x5C0E0E12),
        glassRim = if (isLight) Color(0x33000000) else Color(0x40FFFFFF),
        glassRimInner = if (isLight) Color(0xA6FFFFFF) else Color(0x2EFFFFFF),
        cardBorderTop = Color(themeId.borderHex),
        cardBorderBottom = Color(themeId.borderHex).copy(alpha = 0.55f),
        textPrimary = Color(themeId.textHex),
        textSecondary = Color(themeId.mutedHex),
        textMuted = Color(themeId.muted2Hex),
        accent = accentColor,
        onAccent = onAccent,
        secondaryAccent = Color(0xFF7C6AFF),
        hiResGold = Color(0xFFFFD166),
        losslessCyan = Color(0xFF57FFD4),
        danger = Color(0xFFFF5757),
        warning = Color(0xFFFF9F43),
        success = Color(0xFF38D996),
        renderingBudget = renderingBudget
    )

    val colorScheme = if (isLight) {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.secondaryAccent,
            onSecondary = Color.White,
            background = palette.obsidianBg,
            onBackground = palette.textPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.secondaryAccent,
            onSecondary = Color.White,
            background = palette.obsidianBg,
            onBackground = palette.textPrimary,
            surface = palette.surfaceCard,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    }

    val typography = Typography(
        displaySmall = TextStyle(
            fontFamily = CalSansFontFamily,
            fontSize = LokalType.DisplayLarge,
            lineHeight = 34.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.022).em
        ),
        headlineLarge = TextStyle(
            fontFamily = CalSansFontFamily,
            fontSize = LokalType.DisplayLarge,
            lineHeight = 31.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.022).em
        ),
        headlineMedium = TextStyle(
            fontFamily = CalSansFontFamily,
            fontSize = LokalType.Display,
            lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.022).em
        ),
        titleLarge = TextStyle(
            fontFamily = CalSansFontFamily,
            fontSize = LokalType.TitleLarge,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.02).em
        ),
        titleMedium = TextStyle(
            fontSize = LokalType.BodyLarge,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold
        ),
        bodyLarge = TextStyle(
            fontSize = LokalType.BodyLarge,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal
        ),
        bodyMedium = TextStyle(
            fontSize = LokalType.Body,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Normal
        ),
        labelMedium = TextStyle(
            fontFamily = DMMonoFontFamily,
            fontSize = LokalType.Caption,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum"
        )
    )

    val context = LocalContext.current
    val reducedMotion = remember(context) {
        try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Throwable) {
            false
        }
    }

    CompositionLocalProvider(
        LocalLokalPalette provides palette,
        LocalReducedMotion provides reducedMotion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

/**
 * Precision hairline architectural surface (`.lokal-surface`).
 */
@Composable
fun Modifier.lokalSurface(
    cornerRadius: Dp = LokalRadius.Lg,
    highlightAccent: Boolean = false,
    accentOverride: Color? = null
): Modifier {
    val palette = LocalLokalPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = if (highlightAccent) {
        (accentOverride ?: palette.accent).copy(alpha = 0.45f)
    } else {
        palette.border
    }
    return this
        .clip(shape)
        .background(palette.surfaceCard)
        .border(1.dp, borderColor, shape)
}

@Composable
fun Modifier.lokalSurface2(cornerRadius: Dp = LokalRadius.Md): Modifier {
    val palette = LocalLokalPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .clip(shape)
        .background(palette.surfaceElevated)
        .border(1.dp, palette.border, shape)
}

/** Backwards-compatible alias used across existing screens. */
@Composable
fun Modifier.obsidianCard(
    cornerRadius: Dp = LokalRadius.Lg,
    highlightAccent: Boolean = false,
    accentOverride: Color? = null
): Modifier = lokalSurface(
    cornerRadius = cornerRadius,
    highlightAccent = highlightAccent,
    accentOverride = accentOverride
)

/**
 * Optical Clear Liquid Glass surface (iOS 26/27 Liquid Glass — NO frost):
 * Transparent specular refractive container with crisp 1dp glass rim and top-to-bottom
 * optical sheen. Zero AGSL Haze blur shader, eliminating Samsung AdrenoVK shader compilation
 * stalls while delivering crisp clear liquid glass aesthetics across all devices.
 */
@Composable
fun Modifier.lokalGlass(
    cornerRadius: Dp = LokalRadius.Xxl,
    strong: Boolean = false,
    highlightColor: Color? = null,
    /** Retained for call-site compatibility; clear Liquid Glass never runs a frost/Haze shader. */
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState? = null
): Modifier {
    val palette = LocalLokalPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val isUltra = palette.renderingBudget == RenderingBudget.ULTRA
    val bodyFill = if (palette.isLight) {
        if (strong) Color(0x70FFFFFF) else Color(0x52FFFFFF)
    } else {
        if (strong) Color(0x5C0E0E12) else Color(0x40121216)
    }
    val surfaceBrush = if (isUltra) {
        Brush.verticalGradient(listOf(bodyFill, bodyFill))
    } else if (palette.isLight) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (strong) 0.56f else 0.44f),
                bodyFill,
                Color.White.copy(alpha = 0.24f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (strong) 0.18f else 0.14f),
                bodyFill,
                Color.White.copy(alpha = 0.05f)
            )
        )
    }
    val rimBrush = if (highlightColor != null) {
        Brush.verticalGradient(
            listOf(
                highlightColor.copy(alpha = 0.68f),
                Color.White.copy(alpha = if (palette.isLight) 0.35f else 0.16f),
                highlightColor.copy(alpha = 0.26f)
            )
        )
    } else if (palette.isLight) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.78f),
                Color.Black.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.42f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.38f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.20f)
            )
        )
    }
    return this
        .then(
            if (isUltra) Modifier
            else Modifier.shadow(
                elevation = if (strong) 16.dp else 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (palette.isLight) 0.10f else 0.38f),
                spotColor = Color.Black.copy(alpha = if (palette.isLight) 0.12f else 0.44f)
            )
        )
        .clip(shape)
        .background(surfaceBrush)
        .border(width = 1.dp, brush = rimBrush, shape = shape)
}

@Composable
fun Modifier.liquidGlass(
    cornerRadius: Dp = 28.dp,
    highlightColor: Color? = null
): Modifier = lokalGlass(cornerRadius = cornerRadius, strong = true, highlightColor = highlightColor)

private fun Color.compositeOver(background: Color): Color {
    val a = this.alpha
    val inv = 1f - a
    return Color(
        red = this.red * a + background.red * inv,
        green = this.green * a + background.green * inv,
        blue = this.blue * a + background.blue * inv,
        alpha = (a + background.alpha * inv).coerceIn(0f, 1f)
    )
}

val TabularNumStyle = TextStyle(
    fontFamily = DMMonoFontFamily,
    fontSize = LokalType.Small,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum"
)
