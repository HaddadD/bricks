package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Looks
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Reorder
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Square
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.GameIds
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.Achievement

/**
 * What the screen needs to know about Google Play Games: whether it's set up at all
 * (placeholder ids mean it isn't, and nothing below shows), whether the player is signed
 * in, the achievements this game earned, and the actions.
 */
@Immutable
data class GamesUi(
    val available: Boolean = false,
    val signedIn: Boolean = false,
    val earned: List<Achievement> = emptyList(),
    val onSignIn: () -> Unit = {},
    val onAchievements: () -> Unit = {},
    val onLeaderboards: () -> Unit = {},
    /** Opens the worldwide board; null hides its button. */
    val onWorldwide: (() -> Unit)? = null,
)

/**
 * The header button beside the gear. Signed in, iOS's trophy (Game Center's dashboard),
 * here a menu of the two Play Games screens; signed out, the sign-in action.
 */
@Composable
fun PlayGamesHeaderButton(games: GamesUi, onTap: () -> Unit) {
    if (!games.available) return
    val colors = Bricks.colors
    var menu by remember { mutableStateOf(false) }
    val label = stringResource(if (games.signedIn) R.string.play_games else R.string.sign_in_to_play_games)
    Box {
        Box(
            Modifier
                .size(42.dp)
                .background(colors.chip, CircleShape)
                .semantics { contentDescription = label }
                .testTag("play-games")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    onTap()
                    if (games.signedIn) menu = true else games.onSignIn()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (games.signedIn) Icons.Filled.EmojiEvents else Icons.Filled.SportsEsports,
                contentDescription = null, tint = colors.inkSoft, modifier = Modifier.size(21.dp),
            )
        }
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            modifier = Modifier.background(colors.card),
        ) {
            MenuRow(stringResource(R.string.achievements), Icons.Filled.MilitaryTech) { menu = false; games.onAchievements() }
            MenuRow(stringResource(R.string.leaderboards), Icons.Filled.Leaderboard) { menu = false; games.onLeaderboards() }
        }
    }
}

@Composable
private fun MenuRow(title: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = Bricks.colors
    DropdownMenuItem(
        text = { Text(title, style = rounded(15f, FontWeight.Bold, colors.ink)) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = colors.inkSoft, modifier = Modifier.size(20.dp)) },
        onClick = onClick,
    )
}

/**
 * The achievements this game earned, up to three, then a count of the rest. Port of
 * GameOverView.swift's `earned`.
 */
@Composable
fun EarnedAchievements(list: List<Achievement>) {
    if (list.isEmpty()) return
    val colors = Bricks.colors
    Column(
        Modifier.testTag("earned"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            if (list.size == 1) stringResource(R.string.achievement_earned) else stringResource(R.string.x_achievements_earned, list.size),
            style = rounded(12f, FontWeight.SemiBold, colors.inkSoft),
        )
        for (achievement in list.take(3)) {
            val tint = badgeTint(achievement)
            Row(
                Modifier
                    .background(tint.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(badgeIcon(achievement), contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                Text(
                    stringResource(GameIds.title(achievement)),
                    style = rounded(13f, FontWeight.Bold, tint),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (list.size > 3) {
            Text(stringResource(R.string.x_more, list.size - 3), style = rounded(11f, FontWeight.SemiBold, colors.inkSoft))
        }
    }
}

/**
 * Under Play again: Leaderboards and Achievements when signed in, as on iOS (Play Games
 * has no challenges), or the sign-in action when not.
 */
@Composable
fun PlayGamesButtons(games: GamesUi) {
    val worldwide = games.onWorldwide
    if (!games.available && worldwide == null) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (worldwide != null) {
            CardButton(stringResource(R.string.worldwide), Icons.Filled.Public, Modifier.weight(1f), "worldwide", worldwide)
        }
        if (!games.available) {
            // Play Games is off: only the worldwide board.
        } else if (games.signedIn) {
            CardButton(stringResource(R.string.leaderboards), Icons.Filled.Leaderboard, Modifier.weight(1f), "leaderboards", games.onLeaderboards)
            CardButton(stringResource(R.string.achievements), Icons.Filled.MilitaryTech, Modifier.weight(1f), "achievements", games.onAchievements)
        } else {
            CardButton(stringResource(R.string.sign_in_to_play_games), Icons.Filled.SportsEsports, Modifier.weight(1f), "sign-in", games.onSignIn)
        }
    }
}

@Composable
private fun CardButton(title: String, icon: ImageVector, modifier: Modifier, tag: String, onClick: () -> Unit) {
    val colors = Bricks.colors
    Column(
        modifier
            .background(colors.emptyCell.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.inkSoft, modifier = Modifier.size(18.dp))
        Text(title, style = rounded(10f, FontWeight.Bold, colors.inkSoft), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The badge's shade from the palette, as GameOverView.swift tints it. */
private fun badgeTint(a: Achievement): Color = Color(0xFF000000 or (Achievement.palette[a.color]?.second ?: 0xAD93D5).toLong())

/** Material stand-ins for the SF Symbols on the iOS badges. */
private fun badgeIcon(a: Achievement): ImageVector = when (a) {
    Achievement.SCORE_100, Achievement.SCORE_500, Achievement.SCORE_1000, Achievement.SCORE_2500,
    Achievement.SCORE_5000, Achievement.SCORE_10000 -> Icons.Filled.Star
    Achievement.SCORE_25000 -> Icons.Filled.WorkspacePremium
    Achievement.LINES_1, Achievement.LINES_50, Achievement.LINES_250, Achievement.LINES_1000 -> Icons.Filled.Reorder
    Achievement.LINES_5000, Achievement.CLEAN_SLATE -> Icons.Filled.AutoAwesome
    Achievement.GAME_LINES_50 -> Icons.Filled.Flag
    Achievement.GAME_LINES_150 -> Icons.Filled.SportsScore
    Achievement.DOUBLE, Achievement.TRIPLE, Achievement.QUAD -> Icons.Filled.Layers
    Achievement.SPECTACULAR, Achievement.BOMB -> BricksIcons.Burst
    Achievement.CROSSROADS -> Icons.Filled.Add
    Achievement.CLOSE_CALL -> Icons.Filled.Warning
    Achievement.STREAK_5, Achievement.STREAK_10 -> Icons.Filled.LocalFireDepartment
    Achievement.PIECES_1 -> Icons.Filled.Square
    Achievement.PIECES_500 -> Icons.Filled.GridView
    Achievement.PIECES_5000 -> Icons.Filled.AccountBalance
    Achievement.FULL_SET -> Icons.Filled.Apps
    Achievement.GAMES_10, Achievement.GAMES_50 -> Icons.Filled.SportsEsports
    Achievement.GAMES_200 -> Icons.Filled.Favorite
    Achievement.DAYS_7, Achievement.DAYS_30 -> Icons.Filled.CalendarMonth
    Achievement.GIFTS_1, Achievement.GIFTS_25, Achievement.GIFTS_100 -> Icons.Filled.CardGiftcard
    Achievement.FULLY_STOCKED -> Icons.Filled.Inventory2
    Achievement.HAMMER -> BricksIcons.Hammer
    Achievement.SHUFFLE -> Icons.Filled.Shuffle
    Achievement.ROTATE -> Icons.Filled.Refresh
    Achievement.UNDO -> Icons.AutoMirrored.Filled.Undo
    Achievement.TOOLBOX -> Icons.Filled.Handyman
    Achievement.PURIST -> Icons.Filled.PanTool
    Achievement.LIGHT_SHOW -> Icons.Filled.Looks
}
