package com.meridian11.books.bentobar.ui

import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import java.io.File

/**
 * The settings window's colors: One UI 9 neutral gray scale with Samsung One UI 9 Blue (`#387AFF` light / `#528BFF`
 * dark), the same on every device. (The bar's popups sit on the user's wallpaper and keep the device's colors,
 * [BentoBarTheme].) `PaletteContrastTest` holds every pair that carries text or an outline to the design's contrast
 * table.
 */
@Immutable
class Palette(
    val dark: Boolean,
    /** The header row, and the ground under the system's caption. */
    val chrome: Color,
    /** The window's ground. */
    val surface: Color,
    /** Cards: the bar's, the panel's. */
    val panel: Color,
    /** Segment and switch tracks, tonal buttons, fields, keycaps. */
    val sunk: Color,
    /** Hairlines between rows. */
    val line: Color,
    /** Radio and switch outlines, a switch's track while off. */
    val edge: Color,
    /** Text; secondary text; help. */
    val ink: Color, val ink2: Color, val ink3: Color,
    /** The chosen state, links, the focus ring. */
    val accent: Color,
    /** A selected row. */
    val soft: Color,
    /** The one filled button on a screen, and what stands on it. */
    val primary: Color, val onPrimary: Color,
    /** A command that can't be taken back. */
    val danger: Color,
    /** Notices. */
    val warnGround: Color, val warnInk: Color,
    /** The part of a segment that is up. */
    val raised: Color,
    /** The preview's strip before the real bar's colors are read: its gradient and its text. */
    val strip: List<Color>, val stripInk: Color,
    /** The preview while the service is off. */
    val stripOff: Color, val stripOffInk: Color,
) {
    /** The thumb of something that scrolls. */
    val thumb: Color get() = ink.copy(alpha = 0.28f)

    /**
     * The palette as the Material roles today's pages and Material's own parts (the message bar, a dialog) read, so
     * a page not yet redesigned stands in the same colors as the header above it.
     */
    fun scheme(): ColorScheme {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        val other = if (dark) Light else Dark
        return base.copy(
            primary = primary, onPrimary = onPrimary, primaryContainer = soft, onPrimaryContainer = ink, inversePrimary = other.accent,
            secondary = accent, onSecondary = onPrimary, secondaryContainer = soft, onSecondaryContainer = ink,
            tertiary = accent, onTertiary = onPrimary, tertiaryContainer = warnGround, onTertiaryContainer = warnInk,
            background = surface, onBackground = ink, surface = surface, onSurface = ink,
            surfaceVariant = sunk, onSurfaceVariant = ink2, surfaceTint = Color.Transparent,
            inverseSurface = ink, inverseOnSurface = surface,
            error = danger, onError = panel, errorContainer = warnGround, onErrorContainer = warnInk,
            outline = edge, outlineVariant = line,
            surfaceBright = panel, surfaceDim = sunk,
            surfaceContainerLowest = panel, surfaceContainerLow = panel, surfaceContainer = panel,
            surfaceContainerHigh = sunk, surfaceContainerHighest = sunk,
        )
    }

    companion object {
        // One UI 9 neutral gray scale (gray_01 #FCFCFF, gray_05 #F3F3F5, gray_10 #E9E9EC, gray_15 #E4E4E7,
        // gray_30 #B7B7BB, gray_40 #A3A3A7, gray_50 #848487, gray_60 #636368, gray_70 #4D4D52,
        // gray_80 #3A3A3D, gray_90 #252528, gray_95 #17171A, gray_100 #010102) with One UI 9 Blue (#387AFF / #528BFF).
        val Light = Palette(
            dark = false,
            chrome = Color(0xFFF3F3F5), surface = Color(0xFFF3F3F5), panel = Color(0xFFFCFCFF), sunk = Color(0xFFF3F3F5),
            line = Color(0xFFE4E4E7), edge = Color(0xFF848487),
            ink = Color(0xFF010102), ink2 = Color(0xFF4D4D52), ink3 = Color(0xFF636368),
            accent = Color(0xFF387AFF), soft = Color(0xFFE8F0FF), primary = Color(0xFF387AFF), onPrimary = Color(0xFFFCFCFF),
            danger = Color(0xFFB3261E), warnGround = Color(0xFFFFF1CC), warnInk = Color(0xFF6B4100), raised = Color(0xFFFCFCFF),
            strip = listOf(Color(0xFFDDE9FF), Color(0xFFD6E4FF), Color(0xFFE3ECFF)), stripInk = Color(0xFF010102),
            stripOff = Color(0xFF1D4ED8), stripOffInk = Color(0xFFFCFCFF),
        )
        val Dark = Palette(
            dark = true,
            chrome = Color(0xFF010102), surface = Color(0xFF010102), panel = Color(0xFF17171A), sunk = Color(0xFF252528),
            line = Color(0xFF252528), edge = Color(0xFF848487),
            ink = Color(0xFFFCFCFF), ink2 = Color(0xFFB7B7BB), ink3 = Color(0xFFA3A3A7),
            accent = Color(0xFF528BFF), soft = Color(0xFF13223D), primary = Color(0xFF528BFF), onPrimary = Color(0xFF010102),
            danger = Color(0xFFFFB4AB), warnGround = Color(0xFF3B2F14), warnInk = Color(0xFFF3D38E), raised = Color(0xFF3A3A3D),
            strip = listOf(Color(0xFF284375), Color(0xFF1E3A6E), Color(0xFF2B4C87)), stripInk = Color(0xFFFCFCFF),
            stripOff = Color(0xFF1D4ED8), stripOffInk = Color(0xFFFCFCFF),
        )
    }
}

/**
 * The settings window's text: six sizes, weights 400, 500 and 600, the system's font family (as the pages have it
 * today), no letter spacing, no italics, no capitals. In a window laid out from right to left ([rtl]) a text is set
 * to the right and reads in its own words' direction: the app's words are English, and read as a right-to-left
 * paragraph a sentence's full stop and the arrow's sign change sides ("‹ Behind", pointing the other way).
 */
@Immutable
class Type(private val family: FontFamily?, private val rtl: Boolean = false) {
    private fun style(size: Int, line: Int, weight: FontWeight) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp,
            textDirection = if (rtl) TextDirection.Content else TextDirection.Unspecified, textAlign = if (rtl) TextAlign.Right else TextAlign.Unspecified)

    /** 32 / 700: One UI 9 collapsible hero title. */
    val hero = style(32, 38, FontWeight.Bold)
    /** 26 / 600: the disclosure page's title. */
    val display = style(26, 32, FontWeight.SemiBold)
    /** 20 / 700: One UI 9 compact toolbar / page heading. */
    val heading = style(20, 26, FontWeight.Bold)
    /** 16 / 600: an item's name in Options, section titles, the wordmark. */
    val title = style(16, 22, FontWeight.SemiBold)
    /** 14 / 600: list and area titles, the chosen tab, buttons. */
    val strong = style(14, 20, FontWeight.SemiBold)
    /** 14 / 500: row and setting names, tabs. */
    val label = style(14, 20, FontWeight.Medium)
    /** 14 / 400: a field's text, a choice that is not the chosen one, About's tagline. */
    val body = style(14, 20, FontWeight.Normal)
    /** 13 / 400: the status line, notices, paragraphs; with [FontWeight.Medium] or SemiBold where the design says. */
    val small = style(13, 18, FontWeight.Normal)
    /** 12 / 400: help, keycaps, part labels. */
    val help = style(12, 16, FontWeight.Normal)
    /** 10 / 400: One UI 9 floating bottom navigation pill label (Bold when selected). */
    val navLabel = style(10, 13, FontWeight.Normal)
}

/** Numbers that tick keep their width. */
val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")

/** Spacing: these five and nothing between. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
}

/** Corners: One UI 9 tokens — mini (8dp), thumb (12dp), card (26dp). */
object Radius {
    val small = 8.dp
    val medium = 12.dp
    val large = 26.dp
}

/** The least height (and width, for a square one) of what takes a click. */
object Target {
    val row = 48.dp
    val control = 40.dp
    val tab = 52.dp
}

/**
 * A width that holds words, in the text's size: the design's width at the standard text size and below, and as much
 * wider as the text is larger (twice as wide at twice the size).
 */
@Composable
@ReadOnlyComposable
internal fun Dp.ofText(): Dp = this * LocalDensity.current.fontScale.coerceAtLeast(1f)

/**
 * How many lines a text may take that the design draws on [few]: at the standard text size and below it keeps to them
 * and ends in an ellipsis; at a larger size it takes the lines it needs, since there the room was not made for it.
 */
@Composable
@ReadOnlyComposable
internal fun lines(few: Int = 1): Int = if (LocalDensity.current.fontScale > 1f) Int.MAX_VALUE else few

private val LocalPalette = staticCompositionLocalOf { Palette.Light }
private val LocalType = staticCompositionLocalOf { Type(null) }

/**
 * Whether what is drawn stands in the settings window. The few pieces an item's options share with its popup (a search
 * field) take the window's tokens there, and keep Material's shapes on the device's colors in the popup.
 */
internal val LocalSettingsWindow = staticCompositionLocalOf { false }

/** The settings window's tokens where a composable draws: `Bento.colors.accent`, `Bento.type.label`. */
object Bento {
    val colors: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current
    val type: Type @Composable @ReadOnlyComposable get() = LocalType.current
}

/**
 * The settings window's theme: BentoBar's [Palette] and [Type], and Material 3 on the same colors for the pages
 * and parts that still read Material's roles.
 */
@Composable
fun SettingsTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Palette.Dark else Palette.Light
    val typography = remember { typography() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val type = remember(typography, rtl) { Type(typography.bodyMedium.fontFamily, rtl) }
    CompositionLocalProvider(LocalPalette provides palette, LocalType provides type, LocalSettingsWindow provides true) {
        MaterialTheme(colorScheme = remember(palette) { palette.scheme() }, typography = typography, content = content)
    }
}

/** The bar's popups: Material 3 with the device's dynamic colours and Google Sans where the device has it. */
@Composable
fun BentoBarTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    val typography = remember { typography() }
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}

@OptIn(ExperimentalTextApi::class)
private val OneUiSansFamily: FontFamily? by lazy {
    val vfFile = File("/system/fonts/OneUISans-VF.ttf")
    if (vfFile.exists() && vfFile.canRead()) {
        runCatching {
            FontFamily(
                Font(vfFile, FontWeight.Light, variationSettings = FontVariation.Settings(FontVariation.weight(300))),
                Font(vfFile, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
                Font(vfFile, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
                Font(vfFile, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
                Font(vfFile, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
            )
        }.getOrNull()
    } else null
}

private fun family(vararg names: String): FontFamily? {
    for (n in names) {
        val t = Typeface.create(n, Typeface.NORMAL)
        if (t != Typeface.DEFAULT) return FontFamily(ComposeTypeface(t))
    }
    return null
}

private fun typography(): Typography {
    val base = Typography()
    // One UI 9 system font (/system/fonts/OneUISans-VF.ttf, fallback `sec`), then Google Sans on desktop/non-Samsung devices.
    val text = OneUiSansFamily ?: family("sec") ?: family("google-sans-flex") ?: family("google-sans-text") ?: family("google-sans") ?: return base
    val display = OneUiSansFamily ?: family("sec") ?: family("google-sans-flex") ?: family("google-sans") ?: text
    // One UI Sans and Google Sans are spaced for 0 tracking; Material's defaults (0.25 to 0.5 sp) are tuned for Roboto.
    fun TextStyle.t() = copy(fontFamily = text, letterSpacing = 0.sp)
    fun TextStyle.d() = copy(fontFamily = display, letterSpacing = 0.sp)
    return base.copy(
        displayLarge = base.displayLarge.d(), displayMedium = base.displayMedium.d(), displaySmall = base.displaySmall.d(),
        headlineLarge = base.headlineLarge.d(), headlineMedium = base.headlineMedium.d(), headlineSmall = base.headlineSmall.d(),
        titleLarge = base.titleLarge.d(), titleMedium = base.titleMedium.t(), titleSmall = base.titleSmall.t(),
        bodyLarge = base.bodyLarge.t(), bodyMedium = base.bodyMedium.t(), bodySmall = base.bodySmall.t(),
        labelLarge = base.labelLarge.t(), labelMedium = base.labelMedium.t(), labelSmall = base.labelSmall.t(),
    )
}
