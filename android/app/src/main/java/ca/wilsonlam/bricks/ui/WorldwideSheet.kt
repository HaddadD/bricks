package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TabletMac
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.BoardEntry
import ca.wilsonlam.bricks.game.BoardResult
import ca.wilsonlam.bricks.game.Worldwide
import ca.wilsonlam.bricks.game.WorldwideBoardKind

/**
 * The worldwide board: one high-score board shared with players on iPhone, iPad, Mac and
 * Android, all time and this week's top 100. Signed in to Play Games, the player is on it
 * under their Play Games name, with their own row picked out; signed out, they can read it
 * and sign in from here. Without Play Games it can only be read. [version] changes
 * whenever [worldwide] does, so the sheet redraws.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldwideSheet(worldwide: Worldwide, version: Int, onSignIn: () -> Unit, onDismiss: () -> Unit) {
    val colors = Bricks.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
                .padding(top = 10.dp)
                .testTag("worldwide-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.width(38.dp).height(5.dp).background(colors.inkSoft.copy(alpha = 0.4f), RoundedCornerShape(50)))
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterStart).testTag("worldwide-close")) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.done), tint = colors.ink)
                }
                Row(
                    modifier = Modifier.padding(horizontal = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Public, contentDescription = null, tint = Bricks.playEnd, modifier = Modifier.size(24.dp))
                    Text(stringResource(R.string.worldwide), style = rounded(22f, FontWeight.Black, colors.ink), maxLines = 2)
                }
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp).padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Who(worldwide, onSignIn)
                Boards(worldwide, version)
            }
        }
    }
}

/** Who the player is on the board, or how to get on it. */
@Composable
private fun Who(worldwide: Worldwide, onSignIn: () -> Unit) {
    val colors = Bricks.colors
    val note = rounded(13f, FontWeight.Medium, colors.inkSoft)
    if (worldwide.signedIn) {
        Text(
            stringResource(R.string.worldwide_playing_as, worldwide.identity.nickname ?: ""),
            style = rounded(14f, FontWeight.Bold, colors.inkSoft),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("worldwide-playing-as"),
        )
        Text(stringResource(R.string.worldwide_signed_in_note), style = note, textAlign = TextAlign.Center)
        return
    }
    Text(stringResource(R.string.worldwide_subtitle), style = rounded(15f, FontWeight.SemiBold, colors.inkSoft), textAlign = TextAlign.Center)
    when {
        // No Play Games in this build: the board can only be read.
        !worldwide.canSignIn -> Unit
        // Signed in to Play Games, and the board said no (or hasn't answered yet, below).
        worldwide.playGamesSignedIn && worldwide.signInFailed -> Text(
            stringResource(R.string.worldwide_sign_in_failed),
            style = rounded(13f, FontWeight.Bold, Bricks.urgent),
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("worldwide-sign-in-failed"),
        )
        worldwide.playGamesSignedIn -> Text(stringResource(R.string.worldwide_signed_in_note), style = note, textAlign = TextAlign.Center)
        else -> {
            Text(stringResource(R.string.worldwide_sign_in_note), style = note, textAlign = TextAlign.Center)
            GradientButton(stringResource(R.string.sign_in_to_play_games), Icons.Filled.SportsEsports, "worldwide-sign-in", onSignIn)
        }
    }
}

@Composable
private fun Boards(worldwide: Worldwide, version: Int) {
    val colors = Bricks.colors
    var kind by rememberSaveable { mutableStateOf(WorldwideBoardKind.ALL_TIME) }
    var result by remember { mutableStateOf<BoardResult?>(null) }
    var reload by remember { mutableStateOf(0) }

    // [version] moves on when a score goes up, or on signing in or out: show it.
    LaunchedEffect(kind, reload, version) {
        result = null
        worldwide.board(kind) { result = it }
    }

    // All time | This week
    Row(
        Modifier.fillMaxWidth().background(colors.emptyCell.copy(alpha = 0.55f), RoundedCornerShape(14.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (k in WorldwideBoardKind.entries) {
            val selected = k == kind
            Box(
                Modifier
                    .weight(1f)
                    .background(if (selected) colors.card else Color.Transparent, RoundedCornerShape(11.dp))
                    .clickable { kind = k }
                    .padding(vertical = 9.dp)
                    .testTag("worldwide-tab-${k.path}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (k == WorldwideBoardKind.ALL_TIME) R.string.worldwide_all_time else R.string.worldwide_this_week),
                    style = rounded(14f, FontWeight.ExtraBold, if (selected) colors.ink else colors.inkSoft),
                )
            }
        }
    }

    when (val r = result) {
        null -> Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Bricks.playEnd, modifier = Modifier.size(28.dp))
        }
        BoardResult.Offline -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.worldwide_offline), style = rounded(14f, FontWeight.SemiBold, colors.inkSoft), textAlign = TextAlign.Center)
            TextButton(onClick = { reload++ }) {
                Text(stringResource(R.string.worldwide_try_again), style = rounded(15f, FontWeight.ExtraBold, Bricks.playEnd))
            }
        }
        is BoardResult.Loaded -> {
            if (worldwide.signedIn) {
                Text(
                    r.me?.let { stringResource(R.string.worldwide_your_rank, num(it.rank)) }
                        ?: stringResource(R.string.worldwide_not_ranked),
                    style = rounded(16f, FontWeight.ExtraBold, colors.ink),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("worldwide-rank"),
                )
            }
            if (kind == WorldwideBoardKind.WEEKLY) {
                Text(stringResource(R.string.worldwide_week_resets), style = rounded(12f, FontWeight.Medium, colors.inkSoft))
            }
            if (r.entries.isEmpty()) {
                Text(stringResource(R.string.worldwide_empty), style = rounded(14f, FontWeight.SemiBold, colors.inkSoft), textAlign = TextAlign.Center)
            } else {
                Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(20.dp)).padding(vertical = 6.dp)) {
                    val shown = r.entries.toMutableList()
                    // Ranked below the top 100: the player's own row goes at the end.
                    val me = r.me
                    if (me != null && shown.none { it.you }) shown.add(me)
                    for (entry in shown) EntryRow(entry)
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: BoardEntry) {
    val colors = Bricks.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (entry.you) Bricks.playStart.copy(alpha = 0.18f) else Color.Transparent)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(if (entry.you) "worldwide-me" else "worldwide-entry"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(num(entry.rank), style = rounded(14f, FontWeight.ExtraBold, colors.inkSoft), modifier = Modifier.widthIn(min = 30.dp))
        Icon(platformIcon(entry.platform), contentDescription = entry.platform, tint = colors.inkSoft.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        Text(
            if (entry.you) "${entry.nickname} · ${stringResource(R.string.worldwide_you)}" else entry.nickname,
            style = rounded(15f, if (entry.you) FontWeight.ExtraBold else FontWeight.Bold, colors.ink),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(num(entry.score), style = rounded(15f, FontWeight.ExtraBold, colors.ink))
    }
}

private fun platformIcon(platform: String): ImageVector = when (platform) {
    "android" -> Icons.Filled.Android
    "ipados" -> Icons.Filled.TabletMac
    "macos" -> Icons.Filled.LaptopMac
    "tvos" -> Icons.Filled.Tv
    "visionos" -> Icons.Filled.ViewInAr
    "watchos" -> Icons.Filled.Watch
    else -> Icons.Filled.PhoneIphone
}

@Composable
private fun GradientButton(label: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Bricks.playStart, Bricks.playEnd)), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, style = rounded(16f, FontWeight.Bold, Color.White))
    }
}
