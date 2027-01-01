package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.game.Cell
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.Ghost
import ca.wilsonlam.bricks.game.MemoryStore
import ca.wilsonlam.bricks.game.Palette
import ca.wilsonlam.bricks.game.Scheduler
import ca.wilsonlam.bricks.game.Shape
import ca.wilsonlam.bricks.game.TrayPiece
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A picture of the game for a How to play card: a moment from a real game, posed and drawn
 * by the game's own board, tray and badges. Being drawn rather than a saved image, it
 * follows light and dark mode and the player's language, and can't fall out of date. Port
 * of HowToPlayScene.swift.
 */
@Composable
internal fun HowToPlayScene(moment: Moment, modifier: Modifier = Modifier) {
    val colors = Bricks.colors
    val stage = moment.stage
    val shape = RoundedCornerShape(22.dp)

    // The board never mirrors, so neither does a picture of it.
    Ltr {
        BoxWithConstraints(
            modifier
                .clip(shape)
                .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
                .border(1.dp, colors.chipBorder, shape)
                // The card's words say everything the picture shows.
                .clearAndSetSemantics {},
        ) {
            val cell = cellSize(maxWidth, maxHeight, stage)
            val slot = maxWidth / 3
            Column(
                Modifier
                    .fillMaxSize()
                    // The board fills the width, so what doesn't fit is cropped off the far edge.
                    .wrapContentSize(stage.framing.alignment, unbounded = true)
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (stage.showsScore) Score(stage.game, cell * GameModel.SIZE)
                Box {
                    Board(stage.game, cell, stage.ghost, onTapCell = { _, _ -> }, onGridPositioned = {})
                    stage.held?.let { Held(it, cell) }
                }
                if (stage.framing == Framing.BOTTOM) {
                    Tray(
                        stage.game, cell, slot, vertical = false,
                        draggingIndex = if (stage.held == null) null else 0,
                        onDragChanged = { _, _ -> }, onDragEnded = { _, _ -> }, onRotate = {}, onDragStart = {},
                    )
                }
            }
            // Over the lot and consuming nothing: the board and tray underneath never hear a
            // touch, and a swipe still turns the page.
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                }
            )
        }
    }
}

private fun cellSize(width: Dp, height: Dp, stage: Stage): Dp {
    val span = GameModel.SIZE + 0.36f
    val byWidth = (width.value - 28f) / span
    val cell = if (stage.framing == Framing.WHOLE) {
        min(byWidth, (height.value - 24f - (if (stage.showsScore) 44f else 0f)) / span)
    } else {
        min(byWidth, 40f)
    }
    return max(1f, floor(cell)).dp
}

/** The score as it sits over the board, with the combo badge to its right. */
@Composable
private fun Score(game: GameSnapshot, width: Dp) {
    Box(Modifier.width(width).height(36.dp), contentAlignment = Alignment.Center) {
        Text(
            num(game.score),
            style = rounded(30f, FontWeight.ExtraBold, Bricks.colors.ink),
            maxLines = 1,
            modifier = Modifier.wrapContentSize(unbounded = true),
        )
        if (game.combo >= 2) {
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { ComboBadge(game.combo, game.comboFlared) }
        }
    }
}

/** The piece on its way down, just above the squares it's about to land on. */
@Composable
private fun Held(held: HeldPiece, cell: Dp) {
    val gap = BoardMetrics.gap(cell)
    val inset = BoardMetrics.padding(cell) + gap / 2
    PieceView(
        held.piece.shape, held.piece.colorIndex, cell - gap, gap,
        Modifier.offset(x = inset + cell * (held.col + held.aside), y = inset + cell * (held.row - 1.25f)),
        shadow = Bricks.colors.shadow,
    )
}

// MARK: - The moments

/** What each picture shows. */
internal enum class Moment {
    BOARD, SCORING, COMBOS, GIFTS, RUNNING_OUT;

    internal val stage: Stage
        get() = when (this) {
            BOARD -> Stages.board
            SCORING -> Stages.scoring
            COMBOS -> Stages.combos
            GIFTS -> Stages.gifts
            RUNNING_OUT -> Stages.runningOut
        }
}

/** The whole board, or as much as fits from the score down, or from the tray up. */
internal enum class Framing(val alignment: Alignment) {
    WHOLE(Alignment.Center), TOP(Alignment.TopCenter), BOTTOM(Alignment.BottomCenter)
}

internal class HeldPiece(
    val piece: TrayPiece,
    val row: Int,
    val col: Int,
    /** How far to the side it hangs, in cells, so it doesn't hide what matters. */
    val aside: Float = 0.3f,
)

/** One posed game and how to frame it. */
internal class Stage(
    val game: GameSnapshot,
    val framing: Framing,
    val showsScore: Boolean = false,
    val held: HeldPiece? = null,
    val ghost: Ghost? = null,
)

private object Stages {

    /** A three-bar about to finish a row. */
    val board by lazy {
        val bar = TrayPiece(shape = shape("###"))
        stage(
            cells(
                "..........",
                ".22.......",
                ".2....44..",
                "......44..",
                "..........",
                "55........",
                ".....777..",
                "88...777..",
                "666111...4",
                "00.2.....4",
            ),
            listOf(bar, TrayPiece(shape = shape("##", "##")), TrayPiece(shape = shape("###", "#..", "#.."))),
            Framing.BOTTOM,
            held = HeldPiece(bar, row = 8, col = 6),
        )
    }

    /** One brick about to finish a row and a column at once: the 19 cells the card counts. */
    val scoring by lazy {
        val single = TrayPiece(shape = shape("#"))
        stage(
            cells(
                "....6.....",
                ".22.6.....",
                ".2..6..44.",
                "....6..44.",
                "....5.....",
                "1111.55333",
                "....7.....",
                ".00.7...8.",
                ".0..7.....",
                ".0..5..66.",
            ),
            listOf(single, null, null),
            Framing.WHOLE,
            score = 248,
            held = HeldPiece(single, row = 5, col = 4, aside = 1.1f),
        )
    }

    /** The fifth combo: the badge flares and the board goes rainbow. */
    val combos by lazy {
        stage(
            cells(
                ".##....##.",
                ".##...###.",
                "....##.#..",
                "##..##....",
                "##.....###",
                ".....#....",
                ".###.##..#",
                ".#......##",
                ".#..##....",
                "....##..#.",
            ),
            listOf(null, null, null),
            Framing.TOP,
            score = 965,
            combo = 5,
        )
    }

    /** A two-bar about to clear the row a gift is buried in, with another still in the open. */
    val gifts by lazy {
        val bar = TrayPiece(shape = shape("##"))
        val board = cells(
            "..........",
            "..33......",
            "..........",
            ".....44...",
            ".....44...",
            "77........",
            "77..0.....",
            "....0.....",
            "1166660..4",
            "22...5...4",
        )
        stage(
            board.mapIndexed { r, row ->
                row.mapIndexed { c, cell ->
                    when {
                        r == 8 && c == 3 -> cell.copy(giftMovesLeft = 4)
                        r == 5 && c == 5 -> cell.copy(giftMovesLeft = 8)
                        else -> cell
                    }
                }
            },
            listOf(bar, TrayPiece(shape = shape("##", "#.")), TrayPiece(shape = shape("####"))),
            Framing.BOTTOM,
            held = HeldPiece(bar, row = 8, col = 7),
        )
    }

    /** A full board and three pieces with nowhere to go, which the tray fades out. */
    val runningOut by lazy {
        stage(
            cells(
                "11.66.44.0",
                ".2.66.44.0",
                "22.1111.55",
                "00.3.77.77",
                "0.33.777.7",
                ".44.55.777",
                "1.4466.00.",
                "11.66.3.02",
                ".777.33.22",
                "5577.3.11.",
            ),
            listOf(
                TrayPiece(shape = shape("###", "###", "###")),
                TrayPiece(shape = shape("#####")),
                TrayPiece(shape = shape("###", "..#", "..#")),
            ),
            Framing.BOTTOM,
        )
    }

    /**
     * Poses a game on a throwaway store, so it never reads or writes the player's own, then
     * takes its picture. A score puts the score on show.
     */
    private fun stage(
        board: List<List<Cell>>,
        tray: List<TrayPiece?>,
        framing: Framing,
        score: Int? = null,
        combo: Int = 0,
        held: HeldPiece? = null,
    ): Stage {
        val model = GameModel(MemoryStore(), Scheduler { _, _ -> })
        for (r in 0 until GameModel.SIZE) for (c in 0 until GameModel.SIZE) model.testSetCell(r, c, board[r][c].colorIndex)
        model.testSetTray(tray)
        return Stage(
            game = GameSnapshot.of(model).copy(
                board = board, score = score ?: 0, combo = combo,
                comboFlared = combo > 0 && combo % GameModel.COMBO_RAINBOW == 0,
            ),
            framing = framing,
            showsScore = score != null,
            held = held,
            ghost = held?.let { Ghost.preview(it.piece, it.row, it.col, model) },
        )
    }

    /** A piece from its picture, `#` for a brick. */
    private fun shape(vararg rows: String) = Shape(rows.map { row -> row.map { it == '#' } })

    /** A board from its picture: a digit is a colour, `#` a brick in the rainbow's bands. */
    private fun cells(vararg rows: String): List<List<Cell>> = rows.mapIndexed { r, row ->
        row.mapIndexed { c, mark ->
            Cell(
                colorIndex = when (mark) {
                    '.' -> null
                    '#' -> Palette.rainbowIndex(r, c)
                    else -> mark - '0'
                }
            )
        }
    }
}
