package ca.wilsonlam.bricks.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.PowerUp
import kotlinx.coroutines.launch

/**
 * One card of the deck. `scene` is the picture above the words; the power-up card has
 * `powers` instead, whose list needs the room.
 */
private data class Rule(val title: Int, val blurb: Int, val scene: Moment? = null, val powers: Boolean = false)

private val rules = listOf(
    Rule(R.string.the_board, R.string.drag_a_piece_from_the_tray_onto_the_10_10_board_a3e048, Moment.BOARD),
    Rule(R.string.scoring, R.string.a_point_for_every_brick_you_place_and_a_point_fo_a8280f, Moment.SCORING),
    Rule(R.string.combos, R.string.clear_on_one_turn_and_clear_again_on_the_very_ne_319b52, Moment.COMBOS),
    Rule(R.string.gifts, R.string.every_300_points_or_so_a_gift_lands_on_an_empty_518b6d, Moment.GIFTS),
    Rule(R.string.power_ups, R.string.five_of_each_at_most_tap_one_to_use_it, powers = true),
    Rule(R.string.running_out, R.string.when_none_of_your_three_pieces_fit_anywhere_the_976a18, Moment.RUNNING_OUT),
)

/** The rules, as a deck you swipe through from the settings sheet. Port of HowToPlayView.swift. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowToPlaySheet(onDismiss: () -> Unit) {
    val colors = Bricks.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { rules.size }
    // Room for a picture above the words; a short screen clamps it, and the picture shrinks.
    val height = minOf(740f, LocalConfiguration.current.screenHeightDp * 0.92f).dp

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
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp)
                .padding(top = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (rule.scene != null) Pictured(rule.scene, room - 20.dp) { Words(rule) } else Words(rule)
        }
    }
}

/**
 * The picture over the words. It takes whatever height the words leave of [room], within
 * reason: on a screen too short for both, the card scrolls instead.
 */
@Composable
private fun Pictured(scene: Moment, room: Dp, words: @Composable () -> Unit) {
    Layout(content = {
        HowToPlayScene(scene)
        Box { words() }
    }) { measurables, constraints ->
        val gap = 16.dp.roundToPx()
        val text = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = minOf(constraints.maxWidth, 440.dp.roundToPx())
        val height = (room.roundToPx() - text.height - gap).coerceIn(160.dp.roundToPx(), 440.dp.roundToPx())
        val picture = measurables[0].measure(Constraints.fixed(width, height))
        layout(constraints.maxWidth, height + gap + text.height) {
            picture.place((constraints.maxWidth - width) / 2, 0)
            text.place((constraints.maxWidth - text.width) / 2, height + gap)
        }
    }
}

@Composable
private fun Words(rule: Rule) {
    val colors = Bricks.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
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
