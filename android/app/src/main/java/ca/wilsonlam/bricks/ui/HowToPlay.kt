package ca.wilsonlam.bricks.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.PowerUp
import kotlinx.coroutines.launch

/** One card of the deck. `powers` is filled on the power-up card only. */
private data class Rule(val icon: ImageVector, val tint: Int, val title: Int, val blurb: Int, val powers: Boolean = false)

/**
 * Read fresh rather than fixed at launch: what a repaint looks like depends on the
 * Christmas theme, and the deck is opened from the settings sheet the toggle lives on,
 * so the Combos card would otherwise still promise a rainbow.
 */
private fun rules(festive: Boolean) = listOf(
    Rule(Icons.Filled.Apps, 0xA6BDF7, R.string.the_board, R.string.drag_a_piece_from_the_tray_onto_the_10_10_board_a3e048),
    Rule(Icons.Filled.Tag, 0xF3DE84, R.string.scoring, R.string.a_point_for_every_brick_you_place_and_a_point_fo_a8280f),
    Rule(
        Icons.Filled.LocalFireDepartment, 0xFFB59E, R.string.combos,
        if (festive) R.string.clear_on_one_turn_and_clear_again_on_the_very_ne_005ded
        else R.string.clear_on_one_turn_and_clear_again_on_the_very_ne_319b52,
    ),
    Rule(Icons.Filled.CardGiftcard, 0xFFA8C5, R.string.gifts, R.string.every_300_points_or_so_a_gift_lands_on_an_empty_518b6d),
    Rule(Icons.Filled.AutoAwesome, 0xC8AEF0, R.string.power_ups, R.string.five_of_each_at_most_tap_one_to_use_it, powers = true),
    Rule(Icons.Filled.SportsScore, 0x8FDDE7, R.string.running_out, R.string.when_none_of_your_three_pieces_fit_anywhere_the_976a18),
)

/** The rules, as a deck you swipe through from the settings sheet. Port of HowToPlayView.swift. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowToPlaySheet(onDismiss: () -> Unit) {
    val colors = Bricks.colors
    val rules = rules(colors.isFestive)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { rules.size }
    // Tall enough for the power-up list, the longest card; a short screen clamps it.
    val height = minOf(620f, LocalConfiguration.current.screenHeightDp * 0.92f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = colors.backgroundBottom,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = 0.3f),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(height)
                .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
                .testTag("how-to-play-sheet"),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.how_to_play), style = rounded(22f, FontWeight.Black, colors.ink))
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch { sheet.hide() }.invokeOnCompletion { if (!sheet.isVisible) onDismiss() }
                }) {
                    Text(stringResource(R.string.done), style = rounded(16f, FontWeight.Bold, colors.gift))
                }
            }

            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                Card(rules[page])
            }

            // Hand-drawn dots, tinted like the iPhone app's.
            Row(
                Modifier.fillMaxWidth().padding(bottom = 24.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            ) {
                for (i in rules.indices) {
                    val selected = pager.currentPage == i
                    val width by animateDpAsState(if (selected) 20.dp else 7.dp, spring(dampingRatio = 0.8f), label = "dot")
                    val tint by animateColorAsState(if (selected) colors.gift else colors.inkSoft.copy(alpha = 0.3f), label = "dotTint")
                    Box(Modifier.width(width).height(7.dp).background(tint, RoundedCornerShape(50)))
                }
            }
        }
    }
}

@Composable
private fun Card(rule: Rule) {
    val colors = Bricks.colors
    val tint = hex(rule.tint)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp)
            .padding(top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(72.dp).background(tint.copy(alpha = 0.22f), RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(rule.icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
        }
        Text(stringResource(rule.title), style = rounded(20f, FontWeight.Black, colors.ink))
        Text(
            stringResource(rule.blurb),
            style = rounded(15f, FontWeight.Medium, colors.inkSoft).copy(textAlign = TextAlign.Center, lineHeight = fixed(21f)),
        )
        if (rule.powers) {
            Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(18.dp))) {
                PowerUp.entries.forEachIndexed { index, power ->
                    if (index > 0) {
                        Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(1.dp).background(colors.chipBorder))
                    }
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(26.dp).background(power.tint.copy(alpha = 0.22f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(BricksIcons.forPower(power), contentDescription = null, tint = power.tint, modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(power.title(), style = rounded(14f, FontWeight.Bold, colors.ink))
                            Text(power.summary(), style = rounded(11f, FontWeight.Medium, colors.inkSoft))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
