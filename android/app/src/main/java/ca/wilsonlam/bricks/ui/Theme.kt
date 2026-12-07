package ca.wilsonlam.bricks.ui

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.Palette
import ca.wilsonlam.bricks.game.PowerUp

/** 0xRRGGBB to an opaque colour. */
fun hex(value: Int): Color = Color(0xFF000000.toInt() or value)

/**
 * The same colour with every channel scaled down. The pastel tints are far too light to
 * carry white text, so a surface filled with one uses a deeper version.
 */
fun hex(value: Int, deepened: Float): Color {
    val c = hex(value)
    return Color(c.red * deepened, c.green * deepened, c.blue * deepened, 1f)
}

/**
 * The surface colours from Theme.swift, each with its light and dark value. The bricks
 * themselves (`Palette`) are the same pastels in both.
 */
@Immutable
data class BricksColors(
    val isDark: Boolean,
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val celebrationFoot: Color,
    val boardBackground: Color,
    val emptyCell: Color,
    val emptyCellHighlight: Color,
    val ink: Color,
    val inkSoft: Color,
    val gift: Color,
    val giftGlow: Color,
    val versionInk: Color,
    val chip: Color,
    val card: Color,
    val chipBorder: Color,
    val shadow: Color,
    /** Whether the Christmas theme is on; the colours below already account for it. */
    val isFestive: Boolean = false,
    /**
     * The gift square's mark and its glow. Christmas moves them to holly on pine, which
     * is why they are their own pair rather than a reuse of [gift] — that one is the
     * app's accent, worn by the combo pill, the How-to-play dots and the power-up badges,
     * and taking it along would dress the whole app rather than the board.
     */
    val giftMark: Color = gift,
    val giftMarkGlow: Color = giftGlow,
) {
    companion object {
        val light = BricksColors(
            isDark = false,
            backgroundTop = hex(0xFDF7F2),
            backgroundBottom = hex(0xF0E8F4),
            celebrationFoot = hex(0xFCFCFB),
            boardBackground = hex(0xF6EDE6),
            emptyCell = hex(0xE7DCD3),
            emptyCellHighlight = hex(0xD6C8BD),
            ink = hex(0x5C5059),
            inkSoft = hex(0x9A8D95),
            gift = hex(0xFF7FA6),
            giftGlow = hex(0xFFD4E2),
            versionInk = hex(0xCBBAAE),
            chip = hex(0xFFFFFF),
            card = hex(0xFFFFFF),
            chipBorder = hex(0xE6DAD1),
            shadow = hex(0xC9B8AC),
        )
        val dark = BricksColors(
            isDark = true,
            backgroundTop = hex(0x241F2E),
            backgroundBottom = hex(0x191622),
            celebrationFoot = hex(0x191622),
            boardBackground = hex(0x2E2839),
            emptyCell = hex(0x3B3449),
            emptyCellHighlight = hex(0x4C4360),
            ink = hex(0xF2EDF5),
            inkSoft = hex(0xA79DB3),
            gift = hex(0xFF8FB2),
            giftGlow = hex(0x5A2F42),
            versionInk = hex(0x5B5170),
            chip = hex(0x332C40),
            card = hex(0x2A2436),
            chipBorder = hex(0x453D54),
            shadow = hex(0x000000),
        )

        /**
         * The same surfaces with Christmas on. The background washes blush at the head
         * and pine at the foot, kept faint: the board, the tray and the power-up chips
         * all sit on it and have to stay readable, so it's a wash rather than a colour.
         */
        fun of(isDark: Boolean, festive: Boolean): BricksColors {
            val base = if (isDark) dark else light
            if (!festive) return base
            return base.copy(
                backgroundTop = if (isDark) hex(0x2B1D22) else hex(0xFCF1EF),
                backgroundBottom = if (isDark) hex(0x15201A) else hex(0xE6F0E7),
                isFestive = true,
                giftMark = if (isDark) hex(0xEE7E86) else hex(0xC9565F),
                giftMarkGlow = if (isDark) hex(0x263A2C) else hex(0xDCEDDD),
            )
        }
    }
}

/**
 * Holly and pine taken deep enough to carry white text, for a banner filled with one
 * rather than outlined in it. `index` picks between them, so a given power-up always
 * wears the same colour and neighbours differ — the board's banding, on a capsule.
 */
fun festiveBanner(index: Int): Color = if (index % 2 == 0) hex(0xC9565F) else hex(0x3E8E5E)

object Bricks {
    val urgent = hex(0xE8555F)
    val urgentGlow = hex(0xFFD0D0)

    // The year-round accent pair, worn by the Worldwide sheet and the update screen's
    // step numbers and progress. These are Android's stand-in for `Theme.gift` on iOS,
    // which Christmas leaves alone: it dresses the board and the chrome around it, not
    // every accent in the app.
    val playStart = hex(0xF08FB4)
    val playEnd = hex(0xB39BF0)

    fun block(index: Int) = hex(Palette.blocks[index % Palette.blocks.size])
    fun shade(index: Int) = hex(Palette.blockShades[index % Palette.blockShades.size])
    fun celebrationTop(index: Int?) = hex(Palette.celebrationTops[(index ?: 0) % Palette.celebrationTops.size])

    val colors: BricksColors
        @Composable @ReadOnlyComposable get() = LocalBricksColors.current

    /** The wordmark, in the places it is drawn. */
    val titleColors: List<Color>
        @Composable @ReadOnlyComposable get() =
            if (colors.isFestive) listOf(hex(0xE2606B), hex(0x4FA86B))
            else listOf(hex(0xF08FB4), hex(0xA6BDF7))

    /**
     * The filled buttons that carry white text — "Play again" and "Update". Christmas
     * hands them the deepened holly and pine the banners already wear, since the pastel
     * pair would not hold white at this size.
     */
    val buttonColors: List<Color>
        @Composable @ReadOnlyComposable get() =
            if (colors.isFestive) listOf(festiveBanner(0), festiveBanner(1))
            else listOf(hex(0xF08FB4), hex(0xB39BF0))

    /** What a banner wears when it has no power-up to take a colour from. */
    val bannerTint: Color
        @Composable @ReadOnlyComposable get() = if (colors.isFestive) festiveBanner(0) else colors.gift
}

/**
 * Left to right through two colours.
 *
 * Red sits opposite green on the wheel, so any blend between them averages to a muddy
 * brown at the halfway mark — there is no pair of a festive red and a festive green that
 * doesn't. Christmas therefore holds each colour flat across its own half and trades them
 * over a narrow seam, so the brown is a seam rather than a stretch: about half a letter in
 * the wordmark, and a finger's width on a button, where a wide fill would otherwise show
 * it as a smear. The pastel pair are neighbours on the wheel and blend clean, so they run
 * the whole way.
 */
fun horizontalRun(colors: List<Color>, festive: Boolean): Brush =
    if (festive) {
        Brush.horizontalGradient(
            0f to colors[0], 0.47f to colors[0], 0.53f to colors[1], 1f to colors[1],
        )
    } else {
        Brush.horizontalGradient(colors)
    }

val PowerUp.tint: Color get() = hex(tintHex)

/**
 * The same colour taken deep enough to carry white text, for a banner filled with it.
 *
 * Christmas overrides it: every banner and toast goes holly or pine, chosen by the
 * power-up's place in `entries` so each one keeps a fixed colour and the five don't all
 * land on the same. It costs some of the signal — the banner's hue no longer says *which*
 * power-up is armed, only that one is — which is the price of the theme reaching the
 * chrome as well as the board.
 */
fun PowerUp.bannerTint(festive: Boolean): Color =
    if (festive) festiveBanner(PowerUp.entries.indexOf(this)) else hex(tintHex, 0.66f)

val LocalBricksColors = staticCompositionLocalOf { BricksColors.light }

/**
 * Nunito, a rounded sans, standing in for SF Rounded. It ships as one variable font, so
 * each weight the iPhone app uses is an instance of it. Scripts Nunito doesn't cover
 * (Arabic, Hebrew, Thai, Devanagari, CJK, Greek) fall back to the system font.
 */
@OptIn(ExperimentalTextApi::class)
val Rounded = FontFamily(
    listOf(400, 500, 600, 700, 800, 900).map { w ->
        Font(R.font.nunito, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

/**
 * Text sizes in the iPhone app are fixed points that don't follow Dynamic Type, and the
 * layout is sized around them. This keeps them fixed on Android too (a size in dp rather
 * than scaled sp), so a large system font can't push the board off the screen.
 */
@Composable
@ReadOnlyComposable
fun fixed(points: Float): TextUnit = (points / LocalDensity.current.fontScale).sp

@Composable
@ReadOnlyComposable
fun rounded(points: Float, weight: FontWeight, color: Color = Color.Unspecified) =
    TextStyle(
        fontFamily = Rounded, fontWeight = weight, fontSize = fixed(points), color = color,
        // Each string reads in its own direction, as on iOS: "BRICKS!" stays "BRICKS!"
        // in an Arabic layout instead of having its "!" moved to the front.
        textDirection = TextDirection.Content,
    )

@Composable
fun BricksTheme(dark: Boolean, festive: Boolean, content: @Composable () -> Unit) {
    val colors = BricksColors.of(dark, festive)
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.gift, background = colors.backgroundTop, surface = colors.card,
            onSurface = colors.ink, onBackground = colors.ink, surfaceContainerHigh = colors.card,
        )
    } else {
        lightColorScheme(
            primary = colors.gift, background = colors.backgroundTop, surface = colors.card,
            onSurface = colors.ink, onBackground = colors.ink, surfaceContainerHigh = colors.card,
        )
    }
    // The app has its own dark mode setting, independent of the system's. Sheets and
    // dialogs ask `isSystemInDarkTheme()` to pick their status bar icons, so hand them a
    // configuration that says what the app is showing.
    val base = LocalConfiguration.current
    val configuration = remember(base, dark) {
        Configuration(base).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
    }
    CompositionLocalProvider(LocalBricksColors provides colors, LocalConfiguration provides configuration) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
