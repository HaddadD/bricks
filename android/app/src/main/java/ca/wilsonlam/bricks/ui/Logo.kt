package ca.wilsonlam.bricks.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a lit trail stays once the finger is off it, and how long it takes to go. */
private const val HOLD_MS = 2000L
private const val FADE_MS = 800

/**
 * One touch, from landing to lifting. Each fades on its own clock, so a second tap
 * neither hurries nor holds up the first.
 */
private class Trail(start: Offset) {
    val points = mutableStateListOf(start)
    val lit = Animatable(1f)
}

/**
 * The BRICKS! wordmark over the game. It wears the score's colour until it's touched:
 * wherever a finger goes, the pink-to-blue gradient shows through, holds for two seconds
 * after the touch lifts, then fades back. Dragging across lights the lot. Port of
 * LogoView.swift.
 */
@Composable
fun Logo(points: Float, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val trails = remember { mutableStateListOf<Trail>() }

    Text(
        stringResource(R.string.bricks),
        style = rounded(points, FontWeight.Black, Bricks.colors.ink),
        maxLines = 1,
        modifier = modifier
            .testTag("logo")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val trail = Trail(down.position)
                    trails.add(trail)
                    // However the touch ends, including one the system takes away, its trail fades.
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if (change.position != trail.points.last()) trail.points.add(change.position)
                            change.consume()
                        }
                    } finally {
                        scope.launch {
                            delay(HOLD_MS)
                            trail.lit.animateTo(0f, tween(FADE_MS))
                            trails.remove(trail)
                        }
                    }
                }
            }
            // A layer of its own, so the gradient lands on the letters and nothing behind them.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (trails.isEmpty()) return@drawWithContent
                val gradient = Brush.horizontalGradient(Bricks.titleColors, startX = 0f, endX = size.width)
                val finger = points.dp.toPx()
                for (trail in trails) {
                    val spots = trail.points.toList()
                    val path = Path().apply {
                        moveTo(spots[0].x, spots[0].y)
                        for (spot in spots.drop(1)) lineTo(spot.x, spot.y)
                    }
                    // A fingertip wide, built up from the outside in so the edge is soft.
                    for (step in 1..5) {
                        val width = finger * (1.3f - 0.1f * step)
                        val alpha = trail.lit.value * step / 5f
                        if (spots.size == 1) {
                            drawCircle(gradient, width / 2, spots[0], alpha, blendMode = BlendMode.SrcAtop)
                        } else {
                            drawPath(
                                path, gradient, alpha,
                                Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    }
                }
            },
    )
}
