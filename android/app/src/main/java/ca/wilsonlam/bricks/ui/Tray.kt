package ca.wilsonlam.bricks.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.PowerUp
import ca.wilsonlam.bricks.game.TrayPiece
import kotlin.math.hypot
import kotlin.math.min

object TrayMetrics {
    /** Height of one slot; three of them make up a vertical tray. */
    fun slotHeight(cell: Dp): Dp = cell * 2.7f
    val gap = 2.dp
}

/**
 * The three pieces waiting to be played. Port of TrayView.swift. Slot 1 stays on the
 * left in every language, like the board it feeds; the caller pins it left-to-right.
 */
@Composable
fun Tray(
    game: GameSnapshot,
    cell: Dp,
    slotWidth: Dp,
    vertical: Boolean,
    draggingIndex: Int?,
    /** Where the finger is, in root coordinates. */
    onDragChanged: (Int, Offset) -> Unit,
    onDragEnded: (Int, Boolean) -> Unit,
    onRotate: () -> Unit,
    onDragStart: () -> Unit,
) {
    val natural = cell * 0.62f
    // Stacked slots touch, so a five-long piece standing up has to fit inside its own slot
    // rather than spill into the next one.
    val brick = if (!vertical) natural else min(natural.value, ((TrayMetrics.slotHeight(cell) * 0.94f - TrayMetrics.gap * 4) / 5).value).dp
    // Side of the largest piece (3x3) at tray scale — the hit area every slot gets.
    val grab = brick * 3 + TrayMetrics.gap * 2

    val slots: @Composable () -> Unit = {
        for (i in 0 until 3) {
            Box(Modifier.width(slotWidth).height(TrayMetrics.slotHeight(cell)), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = game.tray[i],
                    contentKey = { it?.id },
                    transitionSpec = {
                        (fadeIn(tween(200)) + scaleIn(spring(dampingRatio = 0.75f), initialScale = 0.6f)) togetherWith ExitTransition.None using SizeTransform(clip = false)
                    },
                    label = "slot$i",
                ) { piece ->
                    if (piece != null) {
                        TraySlot(
                            index = i,
                            piece = piece,
                            playable = game.trayPlayable[i],
                            rotating = game.activePower == PowerUp.ROTATE,
                            dragAllowed = game.activePower == null || game.activePower == PowerUp.ROTATE,
                            brick = brick,
                            grab = grab,
                            hidden = draggingIndex == i,
                            onDragChanged = onDragChanged,
                            onDragEnded = onDragEnded,
                            onRotate = onRotate,
                            onDragStart = onDragStart,
                        )
                    } else {
                        Box(Modifier.size(grab))
                    }
                }
            }
        }
    }
    if (vertical) Column { slots() } else Row { slots() }
}

/**
 * One tray slot. Tapping and dragging share a single gesture, as on iOS: movement past a
 * small threshold is what separates "this is a drag" from "this is a tap", and a tap only
 * means something while Rotate is armed.
 */
@Composable
private fun TraySlot(
    index: Int,
    piece: TrayPiece,
    playable: Boolean,
    rotating: Boolean,
    dragAllowed: Boolean,
    brick: Dp,
    grab: Dp,
    hidden: Boolean,
    onDragChanged: (Int, Offset) -> Unit,
    onDragEnded: (Int, Boolean) -> Unit,
    onRotate: () -> Unit,
    onDragStart: () -> Unit,
) {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val allowed by rememberUpdatedState(dragAllowed)
    val isRotating by rememberUpdatedState(rotating)
    val changed by rememberUpdatedState(onDragChanged)
    val ended by rememberUpdatedState(onDragEnded)
    val rotate by rememberUpdatedState(onRotate)
    val start by rememberUpdatedState(onDragStart)
    val scale by animateFloatAsState(if (rotating) 1.06f else 1f, label = "rotating")
    val label = stringResource(R.string.piece_x, index + 1)

    Box(
        Modifier
            .size(grab)
            .testTag("tray-$index")
            .semantics { contentDescription = label }
            .onGloballyPositioned { coords[0] = it }
            .pointerInput(index) {
                // Movement past this many points counts as a drag rather than a tap.
                val threshold = 8.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragging = false
                    var completed = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val moved = hypot(change.position.x - down.position.x, change.position.y - down.position.y)
                        if (!dragging && allowed && moved > threshold) {
                            dragging = true
                            // Dragging is what ends a rotating session.
                            start()
                        }
                        if (dragging) {
                            coords[0]?.let { changed(index, it.localToRoot(change.position)) }
                            change.consume()
                        }
                        if (!change.pressed) {
                            completed = true
                            break
                        }
                    }
                    if (dragging) {
                        ended(index, completed)
                    } else if (completed && isRotating) {
                        rotate()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        PieceView(
            piece.shape,
            piece.colorIndex,
            brick,
            TrayMetrics.gap,
            // A long bar is taller than the 3x3 grab area; let it spill out, as on iOS,
            // rather than being squeezed into it.
            Modifier.wrapContentSize(unbounded = true).graphicsLayer {
                alpha = if (hidden) 0f else if (playable) 1f else 0.32f
                scaleX = scale; scaleY = scale
            },
        )
        if (rotating) {
            // The dashed ring that says a tap turns the tray.
            val tint = PowerUp.ROTATE.tint
            val pieceW = brick * piece.shape.cols + TrayMetrics.gap * (piece.shape.cols - 1)
            val pieceH = brick * piece.shape.rows + TrayMetrics.gap * (piece.shape.rows - 1)
            Canvas(Modifier.wrapContentSize(unbounded = true).size(pieceW + 12.dp, pieceH + 12.dp).graphicsLayer { scaleX = scale; scaleY = scale }) {
                val line = 2.dp.toPx()
                drawRoundRect(
                    tint,
                    Offset(line / 2, line / 2),
                    Size(size.width - line, size.height - line),
                    CornerRadius(10.dp.toPx()),
                    style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            }
        }
    }
}
