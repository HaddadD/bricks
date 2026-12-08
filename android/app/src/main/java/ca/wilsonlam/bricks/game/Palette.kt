package ca.wilsonlam.bricks.game

import kotlin.random.Random

/**
 * The pastel palette from Theme.swift, as plain 0xRRGGBB values so the rules (and the
 * tests) can use it without Android. `ui/Theme.kt` turns these into Compose colours.
 */
object Palette {

    /**
     * The Christmas theme: every repaint dresses the board in red and green instead of a
     * rainbow or a single colour. On by default; switching it off puts the pastels back.
     *
     * A plain flag, like `Effects.hapticsEnabled`, so the rules can read the choice
     * without owning a reference to `Settings`. The Compose side reads the theme from
     * `BricksColors.isFestive` instead, so a change recomposes.
     */
    var festive: Boolean = true

    /** Nine pastel block colours — one per piece family — then the festive pair. */
    val blocks: List<Int> = listOf(
        0xFFA8C5, // blush
        0xFFB59E, // coral
        0xFFCF9E, // apricot
        0xF3DE84, // butter
        0xA8E6B8, // mint
        0x8FDDE7, // aqua
        0xA6BDF7, // cornflower
        0xC8AEF0, // lilac
        0x7FCDCD, // teal
        // Festive pair, from `yearRoundCount` on. Deeper than the pastels above so they
        // read as red and green rather than blush and mint, but the same soft family.
        // No piece is ever dealt in these: only a Christmas repaint puts them on the board.
        0xEE7E86, // holly
        0x72C089, // pine
    )

    /** Slightly deeper version of each block colour, used for the bottom bevel. */
    val blockShades: List<Int> = listOf(
        0xE98BA9, 0xE99A82, 0xE9B482, 0xDCC46A, 0x8DCB9D, 0x74C2CC, 0x8BA2DC, 0xAD93D5, 0x63B0B0,
        0xD4656E, 0x59A670,
    )

    /** How many of `blocks` a piece can be dealt in; the rest are the festive pair. */
    const val YEAR_ROUND_COUNT = 9

    /**
     * The two festive colours, banded on `row + col` so the board draws diagonal stripes
     * of red and green — the same banding the rainbow uses, with two colours instead of
     * nine.
     */
    fun festiveIndex(row: Int, col: Int): Int = YEAR_ROUND_COUNT + (row + col) % 2

    /** Whether a colour index is one only a Christmas repaint can have put on the board. */
    fun isFestive(index: Int): Boolean = index >= YEAR_ROUND_COUNT

    /**
     * Backgrounds shown for 200 points after each 1000-point milestone. One is picked at
     * random each time, never the same one twice running. Every one fades to the same
     * near-white foot (see ui/Theme.kt).
     */
    val celebrationTops: List<Int> = listOf(
        0xFFA3C6, // blush
        0xFFB098, // coral
        0xA0E2E1, // teal
        0x73DFE8, // aqua
        0x95E8B4, // mint
        0xF8DC74, // yellow
        0xCCACF5, // lilac
    )

    val celebrationCount: Int get() = celebrationTops.size

    /**
     * Palette slot for each of the nine piece families, ordered so that pieces which are
     * easy to confuse by silhouette — the bars especially — land on clearly different
     * hues rather than neighbouring ones.
     */
    private val familyPalette = intArrayOf(8, 5, 3, 6, 1, 4, 7, 2, 0)

    fun familyColor(family: Int): Int = familyPalette[family % familyPalette.size]

    /**
     * The nine pastels in hue order, for the rainbow the board puts on after a five-line
     * clear. Banding it on `row + col` draws diagonal stripes.
     */
    private val rainbowOrder = intArrayOf(1, 2, 3, 4, 8, 5, 6, 7, 0)

    fun rainbowIndex(row: Int, col: Int): Int = rainbowOrder[(row + col) % rainbowOrder.size]

    /**
     * A block colour for the whole board to take over after a multi-line clear.
     * `avoiding` is the colour it is already wearing, so the change always shows.
     */
    fun randomBlock(avoiding: Int?, random: Random = Random.Default): Int =
        (0 until YEAR_ROUND_COUNT).filter { it != avoiding }.randomOrNull(random) ?: 0
}
