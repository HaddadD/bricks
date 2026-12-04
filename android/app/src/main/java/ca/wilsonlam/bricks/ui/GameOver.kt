package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.PowerUp

/** The card over a lost board: the score, the best, and what carries over. Port of GameOverView.swift. */
@Composable
fun GameOver(game: GameSnapshot, games: GamesUi = GamesUi(), onPlayAgain: () -> Unit) {
    val colors = Bricks.colors
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.18f))
            // Swallows taps, so nothing under the card can be played.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(horizontal = 30.dp)
                .widthIn(max = 320.dp)
                .shadow(22.dp, RoundedCornerShape(26.dp), ambientColor = colors.shadow, spotColor = colors.shadow)
                .background(colors.card, RoundedCornerShape(26.dp))
                .padding(24.dp)
                .testTag("game-over"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.no_more_moves), style = rounded(24f, FontWeight.Black, colors.ink))

            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                Stat(stringResource(R.string.score), game.score)
                Stat(stringResource(R.string.best), game.best)
            }

            val kept = PowerUp.entries.filter { game.count(it) > 0 }
            if (kept.isNotEmpty()) {
                Column(
                    Modifier.padding(top = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(stringResource(R.string.kept_for_your_next_game), style = rounded(12f, FontWeight.SemiBold, colors.inkSoft))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        for (power in kept) {
                            Row(
                                Modifier
                                    .background(power.tint.copy(alpha = 0.16f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(BricksIcons.forPower(power), contentDescription = power.title(), tint = power.tint, modifier = Modifier.size(15.dp))
                                Text(num(game.count(power)), style = rounded(11f, FontWeight.ExtraBold, power.tint))
                            }
                        }
                    }
                }
            }

            if (games.available) EarnedAchievements(games.earned)

            Box(
                Modifier
                    .padding(top = 4.dp)
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(listOf(Bricks.playStart, Bricks.playEnd)),
                        RoundedCornerShape(16.dp),
                    )
                    .clickable(onClick = onPlayAgain)
                    .padding(vertical = 13.dp)
                    .testTag("play-again"),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.play_again), style = rounded(16f, FontWeight.Bold, Color.White))
            }

            PlayGamesButtons(games)
        }
    }
}

@Composable
private fun Stat(label: String, value: Int) {
    val colors = Bricks.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = rounded(11f, FontWeight.Bold, colors.inkSoft))
        Text(num(value), style = rounded(28f, FontWeight.ExtraBold, colors.ink))
    }
}
