package ca.wilsonlam.bricks.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.Ghost
import ca.wilsonlam.bricks.game.GridPoint
import ca.wilsonlam.bricks.game.PowerUp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object BoardMetrics {
    /** Inset between the board's edge and its grid. */
    fun padding(cell: Dp): Dp = max(5f, cell.value * 0.18f).dp
    fun gap(cell: Dp): Dp = max(2f, cell.value * 0.09f).dp
}

/**
 * The 10×10 board. Port of BoardView.swift.
 *
 * The grid is drawn by index and read back by raw coordinate: a tap divides its x by the
 * cell size and drag targeting subtracts the grid's origin. The caller pins it
 * left-to-right, so in Arabic or Hebrew column 0 stays on the left while the chrome
 * around it mirrors.
 */
@Composable
fun Board(
    game: GameSnapshot,
    cell: Dp,
    ghost: Ghost?,
    onTapCell: (Int, Int) -> Unit,
    onGridPositioned: (LayoutCoordinates) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Bricks.colors
    val pad = BoardMetrics.padding(cell)
    val side = cell * GameModel.SIZE + pad * 2
    val tap by rememberUpdatedState(onTapCell)

    Box(
        modifier
            .size(side)
            .shadow(10.dp, RoundedCornerShape(cell * 0.5f), ambientColor = colors.shadow, spotColor = colors.shadow)
            .background(colors.boardBackground, RoundedCornerShape(cell * 0.5f))
            .testTag("board"),
    ) {
        Box(
            Modifier
                .padding(pad)
                .size(cell * GameModel.SIZE)
                .onGloballyPositioned(onGridPositioned)
                .pointerInput(cell) {
                    detectTapGestures(onTap = { point ->
                        val c = floor(point.x / cell.toPx()).toInt()
                        val r = floor(point.y / cell.toPx()).toInt()
                        if (r in 0 until GameModel.SIZE && c in 0 until GameModel.SIZE) tap(r, c)
                    })
                },
        ) {
            Column {
                for (r in 0 until GameModel.SIZE) {
                    Row {
                        for (c in 0 until GameModel.SIZE) CellView(game, r, c, cell, ghost)
                    }
                }
            }
            BombAim(game, cell)
        }
    }
}

@Composable
private fun CellView(game: GameSnapshot, r: Int, c: Int, cell: Dp, ghost: Ghost?) {
    val colors = Bricks.colors
    val point = GridPoint(r, c)
    val data = game.board[r][c]
    val gap = BoardMetrics.gap(cell)
    val inner = cell - gap
    val isClearing = point in game.clearing
    val isBlasting = point in game.blasting
    val ghostHit = ghost?.points?.contains(point) == true
    val lineHint = ghost != null && (r in ghost.completedRows || c in ghost.completedCols)

    val clear by animateFloatAsState(if (isClearing) 1f else 0f, tween(160), label = "clear")
    val blast by animateFloatAsState(if (isBlasting) 1f else 0f, tween(140), label = "blast")

    // A brick dropping in springs up from a little smaller, as on iOS.
    val pop = remember { Animatable(1f) }
    val filled = data.isFilled
    val wasFilled = remember { booleanArrayOf(filled) }
    LaunchedEffect(filled) {
        if (filled && !wasFilled[0]) {
            pop.snapTo(0.7f)
            pop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
        }
        wasFilled[0] = filled
    }

    Box(Modifier.size(cell), contentAlignment = Alignment.Center) {
        // Empty well.
        Box(
            Modifier
                .size(inner)
                .background(
                    if (lineHint && !filled) colors.emptyCellHighlight else colors.emptyCell,
                    RoundedCornerShape(inner * 0.22f),
                )
        )
        val colorIndex = data.colorIndex
        if (colorIndex != null) {
            val scale = (1f + 0.28f * clear) * (1f - 0.4f * blast) * pop.value
            Box(
                Modifier.graphicsLayer {
                    scaleX = scale; scaleY = scale
                    alpha = (1f - max(clear, blast)) * min(1f, pop.value * 1.4f - 0.4f).coerceAtLeast(0f)
                }
            ) {
                AnimatedBrick(colorIndex, inner, data.giftMovesLeft)
                if (lineHint) {
                    // SwiftUI's `.brightness(0.06)` on a completing line.
                    Box(Modifier.size(inner).background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(inner * 0.22f)))
                }
            }
        } else if (ghostHit && ghost != null) {
            Brick(ghost.colorIndex, inner, Modifier.graphicsLayer { alpha = 0.45f; scaleX = 0.92f; scaleY = 0.92f })
        } else if (data.giftMovesLeft != null) {
            GiftMark(data.giftMovesLeft, inner)
        }
    }
}

/**
 * Where the bomb is pointed, drawn as a dashed outline round the 3×3 it would take with
 * a tick in the middle to tap. Clipped to the board, so an aim at the edge outlines only
 * the squares that are really in range.
 */
@Composable
private fun BombAim(game: GameSnapshot, cell: Dp) {
    val aim = game.bombAim
    val last = remember { arrayOfNulls<GridPoint>(1) }
    if (aim != null) last[0] = aim
    val shown = aim ?: last[0]
    val armed = remember { booleanArrayOf(false) }
    if (aim != null) armed[0] = game.bombArmed

    AnimatedVisibility(
        visible = aim != null,
        enter = scaleIn(initialScale = 0.85f, animationSpec = spring(dampingRatio = 0.7f)) + fadeIn(),
        exit = scaleOut(targetScale = 0.85f) + fadeOut(tween(150)),
    ) {
        if (shown == null) return@AnimatedVisibility
        val tint = PowerUp.BOMB.bannerTint(Bricks.colors.isFestive)
        val gap = BoardMetrics.gap(cell)
        val inner = cell - gap
        val minRow = max(0, shown.r - 1)
        val minCol = max(0, shown.c - 1)
        val rows = min(GameModel.SIZE - 1, shown.r + 1) - minRow + 1
        val cols = min(GameModel.SIZE - 1, shown.c + 1) - minCol + 1

        Box(Modifier.size(cell * GameModel.SIZE)) {
            Canvas(Modifier.size(cell * GameModel.SIZE)) {
                val cellPx = cell.toPx()
                val gapPx = gap.toPx()
                val topLeft = Offset(minCol * cellPx + gapPx / 2, minRow * cellPx + gapPx / 2)
                val size = Size(cols * cellPx - gapPx, rows * cellPx - gapPx)
                val radius = CornerRadius(inner.toPx() * 0.3f)
                drawRoundRect(tint.copy(alpha = 0.14f), topLeft, size, radius)
                val line = 2.5.dp.toPx()
                drawRoundRect(
                    tint,
                    topLeft + Offset(line / 2, line / 2),
                    Size(size.width - line, size.height - line),
                    radius,
                    style = Stroke(width = line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            if (armed[0]) {
                val tick = inner * 0.92f
                Box(
                    Modifier
                        .offset(x = cell * shown.c + (cell - tick) / 2, y = cell * shown.r + (cell - tick) / 2)
                        .size(tick)
                        .shadow(4.dp, CircleShape, ambientColor = Bricks.colors.shadow, spotColor = Bricks.colors.shadow)
                        .background(tint, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(inner * 0.6f))
                }
            }
        }
    }
}
