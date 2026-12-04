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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.TabletMac
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.BoardEntry
import ca.wilsonlam.bricks.game.BoardResult
import ca.wilsonlam.bricks.game.NicknameResult
import ca.wilsonlam.bricks.game.Worldwide
import ca.wilsonlam.bricks.game.WorldwideBoardKind
import ca.wilsonlam.bricks.game.WorldwideNotice

/**
 * The worldwide board: one high-score board shared with players on iPhone, iPad, Mac and
 * Android. Joining takes a nickname; after that, the all-time and weekly top 100 with the
 * player's own row picked out, a nickname change, and leaving (which deletes everything).
 * [version] changes whenever [worldwide] does, so the sheet redraws.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldwideSheet(worldwide: Worldwide, version: Int, onDismiss: () -> Unit) {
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(top = 10.dp, bottom = 24.dp)
                .testTag("worldwide-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.width(38.dp).height(5.dp).background(colors.inkSoft.copy(alpha = 0.4f), RoundedCornerShape(50)))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Public, contentDescription = null, tint = Bricks.playEnd, modifier = Modifier.size(24.dp))
                Text(stringResource(R.string.worldwide), style = rounded(22f, FontWeight.Black, colors.ink))
            }
            if (worldwide.joined) Boards(worldwide, version) else Join(worldwide)
        }
    }
}

@Composable
private fun Join(worldwide: Worldwide) {
    val colors = Bricks.colors
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<NicknameResult?>(null) }
    fun submit() {
        if (busy) return
        busy = true
        problem = null
        worldwide.join(name) { result ->
            busy = false
            if (result != NicknameResult.OK) problem = result
        }
    }
    if (worldwide.notice == WorldwideNotice.GONE) {
        // Back here because the server no longer has this player (left on another
        // device, or removed): say so, rather than just showing the join screen again.
        Text(
            stringResource(R.string.worldwide_gone),
            style = rounded(13f, FontWeight.Bold, Bricks.urgent),
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("worldwide-gone"),
        )
    }
    Text(
        stringResource(R.string.worldwide_join_body),
        style = rounded(15f, FontWeight.SemiBold, colors.inkSoft),
        textAlign = TextAlign.Center,
    )
    NicknameField(name, onChange = { name = it; problem = null }, onDone = ::submit)
    problem?.let { Problem(it) }
    GradientButton(stringResource(R.string.worldwide_join), busy, "worldwide-join", ::submit)
    Text(
        stringResource(R.string.worldwide_privacy),
        style = rounded(12f, FontWeight.Medium, colors.inkSoft),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun NicknameField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val colors = Bricks.colors
    OutlinedTextField(
        value = value,
        onValueChange = { if (Worldwide.nicknameLength(it) <= Worldwide.MAX_NICKNAME + 4) onChange(it) },
        modifier = Modifier.fillMaxWidth().testTag("worldwide-nickname"),
        singleLine = true,
        label = { Text(stringResource(R.string.worldwide_nickname), style = rounded(13f, FontWeight.SemiBold)) },
        supportingText = { Text(stringResource(R.string.worldwide_nickname_hint), style = rounded(11f, FontWeight.Medium, colors.inkSoft)) },
        textStyle = rounded(17f, FontWeight.Bold, colors.ink),
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Bricks.playEnd,
            unfocusedBorderColor = colors.chipBorder,
            focusedLabelColor = Bricks.playEnd,
            cursorColor = Bricks.playEnd,
            focusedContainerColor = colors.card,
            unfocusedContainerColor = colors.card,
        ),
    )
}

@Composable
private fun Problem(result: NicknameResult) {
    val text = when (result) {
        NicknameResult.OK -> return
        NicknameResult.NOT_ALLOWED -> R.string.worldwide_not_allowed
        NicknameResult.LENGTH -> R.string.worldwide_nickname_hint
        NicknameResult.CHARACTERS -> R.string.worldwide_bad_characters
        NicknameResult.TOO_MANY -> R.string.worldwide_too_many
        NicknameResult.UNVERIFIED -> R.string.worldwide_unverified
        NicknameResult.OFFLINE -> R.string.worldwide_offline
        NicknameResult.GONE -> R.string.worldwide_gone
    }
    Text(
        stringResource(text),
        style = rounded(13f, FontWeight.Bold, Bricks.urgent),
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag("worldwide-problem"),
    )
}

@Composable
private fun Boards(worldwide: Worldwide, version: Int) {
    val colors = Bricks.colors
    var kind by rememberSaveable { mutableStateOf(WorldwideBoardKind.ALL_TIME) }
    var result by remember { mutableStateOf<BoardResult?>(null) }
    var reload by remember { mutableStateOf(0) }
    var renaming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    // [version] moves on when a score goes up or the nickname changes: show it.
    LaunchedEffect(kind, reload, version) {
        result = null
        worldwide.board(kind) { result = it }
    }

    Text(
        stringResource(R.string.worldwide_playing_as, worldwide.identity.nickname ?: ""),
        style = rounded(14f, FontWeight.Bold, colors.inkSoft),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )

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

    if (worldwide.notice == WorldwideNotice.UNVERIFIED) {
        Text(
            stringResource(R.string.worldwide_unverified),
            style = rounded(13f, FontWeight.Bold, Bricks.urgent),
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("worldwide-unverified"),
        )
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
            Text(
                r.me?.let { stringResource(R.string.worldwide_your_rank, num(it.rank)) }
                    ?: stringResource(R.string.worldwide_not_ranked),
                style = rounded(16f, FontWeight.ExtraBold, colors.ink),
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("worldwide-rank"),
            )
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

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SoftButton(stringResource(R.string.worldwide_change_nickname), Modifier.weight(1f), "worldwide-rename") { renaming = true }
        SoftButton(stringResource(R.string.worldwide_leave), Modifier.weight(1f), "worldwide-leave", Bricks.urgent) { leaving = true }
    }

    if (renaming) Rename(worldwide, onDone = { renaming = false })
    if (leaving) Leave(worldwide, onDone = { leaving = false })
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
private fun Rename(worldwide: Worldwide, onDone: () -> Unit) {
    val colors = Bricks.colors
    var name by rememberSaveable { mutableStateOf(worldwide.identity.nickname ?: "") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<NicknameResult?>(null) }
    fun save() {
        if (busy) return
        busy = true
        problem = null
        worldwide.rename(name) { result ->
            busy = false
            if (result == NicknameResult.OK) onDone() else problem = result
        }
    }
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = colors.card,
        shape = RoundedCornerShape(26.dp),
        title = { Text(stringResource(R.string.worldwide_change_nickname), style = rounded(19f, FontWeight.Black, colors.ink)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NicknameField(name, onChange = { name = it; problem = null }, onDone = ::save)
                problem?.let { Problem(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = !busy, modifier = Modifier.testTag("worldwide-save")) {
                Text(stringResource(R.string.worldwide_save), style = rounded(16f, FontWeight.ExtraBold, Bricks.playEnd))
            }
        },
        dismissButton = {
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.cancel), style = rounded(16f, FontWeight.Bold, colors.inkSoft))
            }
        },
    )
}

@Composable
private fun Leave(worldwide: Worldwide, onDone: () -> Unit) {
    val colors = Bricks.colors
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = colors.card,
        shape = RoundedCornerShape(26.dp),
        title = { Text(stringResource(R.string.worldwide_leave_title), style = rounded(19f, FontWeight.Black, colors.ink)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.worldwide_leave_body), style = rounded(15f, FontWeight.Medium, colors.inkSoft))
                if (failed) Text(stringResource(R.string.worldwide_offline), style = rounded(13f, FontWeight.Bold, Bricks.urgent))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    busy = true
                    failed = false
                    worldwide.leave { ok -> busy = false; if (ok) onDone() else failed = true }
                },
                enabled = !busy,
                modifier = Modifier.testTag("worldwide-leave-confirm"),
            ) {
                Text(stringResource(R.string.worldwide_leave_confirm), style = rounded(16f, FontWeight.ExtraBold, Bricks.urgent))
            }
        },
        dismissButton = {
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.cancel), style = rounded(16f, FontWeight.Bold, colors.inkSoft))
            }
        },
    )
}

@Composable
private fun GradientButton(label: String, busy: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Bricks.playStart, Bricks.playEnd)), RoundedCornerShape(16.dp))
            .clickable(enabled = !busy, onClick = onClick)
            .padding(vertical = 13.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        else Text(label, style = rounded(16f, FontWeight.Bold, Color.White))
    }
}

@Composable
private fun SoftButton(label: String, modifier: Modifier, tag: String, tint: Color = Bricks.colors.inkSoft, onClick: () -> Unit) {
    Box(
        modifier
            .background(Bricks.colors.card, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = rounded(14f, FontWeight.Bold, tint), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
