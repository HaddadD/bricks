package ca.wilsonlam.bricks.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.game.PowerUp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Stand-ins for the SF Symbols the iPhone app uses. Material has a shuffle, a clockwise
 * arrow and an undo arrow; the hammer and the bomb's starburst are drawn here.
 */
object BricksIcons {

    /** SF Symbols' `burst.fill`: a twelve-point starburst. */
    val Burst: ImageVector by lazy {
        ImageVector.Builder("Burst", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                val points = 12
                for (i in 0 until points * 2) {
                    val radius = if (i % 2 == 0) 11.2f else 6.2f
                    val angle = -PI / 2 + i * PI / points
                    val x = 12f + (radius * cos(angle)).toFloat()
                    val y = 12f + (radius * sin(angle)).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }.build()
    }

    /** SF Symbols' `hammer.fill`: a claw hammer, head up and to the left. */
    val Hammer: ImageVector by lazy {
        ImageVector.Builder("Hammer", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                // Handle, running down to the bottom right.
                moveTo(10.2f, 9.6f)
                lineTo(12.6f, 7.2f)
                lineTo(21.2f, 16.0f)
                curveTo(21.9f, 16.7f, 21.9f, 17.8f, 21.2f, 18.5f)
                lineTo(20.5f, 19.2f)
                curveTo(19.8f, 19.9f, 18.7f, 19.9f, 18.0f, 19.2f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                // Head, with the striking face on the left and the claw curling back.
                roundedHead()
            }
        }.build()
    }

    private fun PathBuilder.roundedHead() {
        moveTo(2.6f, 9.0f)
        lineTo(8.4f, 3.2f)
        curveTo(9.6f, 2.0f, 11.6f, 1.6f, 13.2f, 2.2f)
        lineTo(16.6f, 3.6f)
        curveTo(17.1f, 3.8f, 17.2f, 4.4f, 16.8f, 4.8f)
        lineTo(16.4f, 5.2f)
        curveTo(15.9f, 5.0f, 14.6f, 4.9f, 13.8f, 5.6f)
        lineTo(9.1f, 10.3f)
        lineTo(6.6f, 12.8f)
        curveTo(6.0f, 13.4f, 5.1f, 13.4f, 4.5f, 12.8f)
        lineTo(2.6f, 10.9f)
        curveTo(2.1f, 10.4f, 2.1f, 9.5f, 2.6f, 9.0f)
        close()
    }

    fun forPower(power: PowerUp): ImageVector = when (power) {
        PowerUp.HAMMER -> Hammer
        PowerUp.BOMB -> Burst
        PowerUp.SHUFFLE -> Icons.Filled.Shuffle
        PowerUp.ROTATE -> Icons.Filled.Refresh
        PowerUp.UNDO -> Icons.AutoMirrored.Filled.Undo
    }
}
