package ca.wilsonlam.bricks.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.game.Shape
import kotlin.math.max

/**
 * A single rounded pastel brick, used on the board, in the tray and while dragging: a
 * deeper bevel along the bottom, the block colour over it, and a thin highlight across
 * the top. Port of `BrickView` in Theme.swift.
 */
@Composable
fun Brick(colorIndex: Int, size: Dp, modifier: Modifier = Modifier, giftMovesLeft: Int? = null) =
    Brick(Bricks.block(colorIndex), Bricks.shade(colorIndex), size, modifier, giftMovesLeft)

/** A brick on the board, which eases into its new colour when the survivors are repainted. */
@Composable
fun AnimatedBrick(colorIndex: Int, size: Dp, giftMovesLeft: Int?) {
    val face by animateColorAsState(Bricks.block(colorIndex), tween(450), label = "face")
    val bevel by animateColorAsState(Bricks.shade(colorIndex), tween(450), label = "bevel")
    Brick(face, bevel, size, Modifier, giftMovesLeft)
}

@Composable
fun Brick(face: Color, bevel: Color, size: Dp, modifier: Modifier = Modifier, giftMovesLeft: Int? = null) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val s = this.size.width
            val corner = max(3.dp.toPx(), s * 0.22f)
            drawRoundRect(bevel, cornerRadius = CornerRadius(corner))
            val bottom = max(1.dp.toPx(), s * 0.09f)
            drawRoundRect(
                Brush.verticalGradient(listOf(face.copy(alpha = 0.98f), face), 0f, s - bottom),
                size = Size(s, s - bottom),
                cornerRadius = CornerRadius(corner),
            )
            // The highlight: inset 16% each side, from 13% down to 20% of the height.
            drawRoundRect(
                Color.White.copy(alpha = 0.35f),
                topLeft = Offset(s * 0.16f, s * 0.13f),
                size = Size(s * 0.68f, s * 0.07f),
                cornerRadius = CornerRadius(corner * 0.8f),
            )
        }
        if (giftMovesLeft != null) GiftMark(giftMovesLeft, size, onBrick = true)
    }
}

/**
 * The gift marker: a wrapped-gift glyph with the moves it has left before expiring.
 * Shown both on an open square and on top of the brick that covers it.
 */
@Composable
fun GiftMark(movesLeft: Int, size: Dp, onBrick: Boolean = false) {
    val colors = Bricks.colors
    // Runs hot as the gift is about to expire.
    val urgent = movesLeft <= 3
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (!onBrick) {
            Box(Modifier.size(size * 0.95f).background(if (urgent) Bricks.urgentGlow else colors.giftMarkGlow, CircleShape))
        }
        val glyph = size * (if (onBrick) 0.44f else 0.5f)
        Icon(
            Icons.Filled.CardGiftcard,
            contentDescription = null,
            tint = if (onBrick) Color.White else (if (urgent) Bricks.urgent else colors.giftMark),
            modifier = Modifier
                .offset(y = -size * 0.09f)
                .size(glyph)
                .then(if (onBrick) Modifier.shadow(size * 0.1f, CircleShape, ambientColor = colors.giftMark, spotColor = colors.giftMark, clip = false) else Modifier),
        )
        Text(
            num(movesLeft),
            style = rounded(size.value * 0.34f, FontWeight.Black, Color.White).copy(textAlign = TextAlign.Center, lineHeight = fixed(size.value * 0.4f)),
            modifier = Modifier
                .offset(y = size * 0.28f)
                .background(if (urgent) Bricks.urgent else colors.giftMark, RoundedCornerShape(50))
                .padding(horizontal = size * 0.09f),
        )
    }
}

/** Draws a piece's footprint at an arbitrary brick size. */
@Composable
fun PieceView(
    shape: Shape,
    colorIndex: Int,
    brickSize: Dp,
    gap: Dp = 2.dp,
    modifier: Modifier = Modifier,
    /** A shadow under each brick, for the piece being dragged. */
    shadow: Color? = null,
) {
    val brickModifier = if (shadow == null) Modifier else Modifier.shadow(
        6.dp, RoundedCornerShape(max(3f, brickSize.value * 0.22f).dp), clip = false,
        ambientColor = shadow, spotColor = shadow,
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        for (r in 0 until shape.rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (c in 0 until shape.cols) {
                    if (shape.grid[r][c]) Brick(colorIndex, brickSize, brickModifier) else Spacer(Modifier.size(brickSize))
                }
            }
        }
    }
}
