package ca.wilsonlam.bricks.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.PowerUp

/**
 * The five power-up chips with their counts. Port of PowerUpBar.swift. The count badge
 * sits on each chip's top-right corner; the caller keeps the bar left-to-right, as iOS
 * does, so the badge never lands over its own icon.
 */
@Composable
fun PowerUpBar(game: GameSnapshot, onTap: (PowerUp) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (power in PowerUp.entries) {
            Chip(game, power, onTap, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Chip(game: GameSnapshot, power: PowerUp, onTap: (PowerUp) -> Unit, modifier: Modifier) {
    val colors = Bricks.colors
    val count = game.count(power)
    val owned = count > 0
    val active = game.activePower == power
    val scale by animateFloatAsState(if (active) 1.06f else 1f, label = "chip")
    val shape = RoundedCornerShape(16.dp)
    val label = stringResource(R.string.x_x_left, power.title(), count)

    Box(
        modifier
            .height(52.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .testTag("power-${power.rawValue}")
            .semantics { contentDescription = label }
            .clickable(
                enabled = owned,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onTap(power) },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .shadow(if (owned) 4.dp else 2.dp, shape, ambientColor = colors.shadow, spotColor = colors.shadow)
                // The armed tint goes over an opaque chip, so the shadow can't show through it.
                .background(colors.chip, shape)
                .background(if (active) power.tint.copy(alpha = 0.35f) else colors.chip, shape)
                .border(if (active) 2.5.dp else 1.dp, if (active) power.tint else colors.chipBorder, shape),
        )
        Icon(
            BricksIcons.forPower(power),
            contentDescription = null,
            tint = if (owned) power.tint else colors.inkSoft.copy(alpha = 0.45f),
            modifier = Modifier.size(24.dp).align(Alignment.Center),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 6.dp, y = (-6).dp)
                .size(19.dp)
                .background(
                    when {
                        count >= PowerUp.MAX_PER_TYPE -> colors.gift
                        owned -> power.tint
                        else -> colors.inkSoft.copy(alpha = 0.35f)
                    },
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(num(count), style = rounded(11f, FontWeight.ExtraBold, Color.White))
        }
    }
}
