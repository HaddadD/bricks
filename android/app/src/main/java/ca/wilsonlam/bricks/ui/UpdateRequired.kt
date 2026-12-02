package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.update.UpdateFallback
import ca.wilsonlam.bricks.update.UpdatePhase
import ca.wilsonlam.bricks.update.UpdateScreen

/**
 * Covers the game when this copy must update: UpdateRequiredView.swift, with the same
 * title, words and button, plus what installing on Android needs: download progress,
 * the "install unknown apps" permission for GitHub copies, and a fallback link.
 */
@Composable
fun UpdateRequired(
    screen: UpdateScreen,
    onUpdate: () -> Unit,
    onAllowInstalls: () -> Unit,
    onFallback: () -> Unit,
    onUninstall: () -> Unit = {},
) {
    val colors = Bricks.colors
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
            // Swallows taps, so nothing underneath can be played.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding()
            .testTag("update-required"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(28.dp).widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.bricks),
                style = rounded(34f, FontWeight.Black).merge(
                    TextStyle(brush = Brush.horizontalGradient(listOf(Bricks.titleStart, Bricks.titleEnd))),
                ),
            )
            if (screen.moveToPlay) {
                MoveToPlay(onUninstall = onUninstall, onGetIt = onUpdate)
                return@Column
            }
            Text(
                screen.version?.let { stringResource(R.string.version_x_is_out, it) }
                    ?: stringResource(R.string.update_new_version_is_out),
                style = rounded(20f, FontWeight.ExtraBold, colors.ink),
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.update_to_keep_playing_your_game_and_best_score_36dc04),
                style = rounded(15f, FontWeight.SemiBold, colors.inkSoft),
                textAlign = TextAlign.Center,
            )

            when (screen.phase) {
                UpdatePhase.DOWNLOADING, UpdatePhase.INSTALLING -> Working(screen)
                UpdatePhase.NEEDS_PERMISSION -> {
                    Note(stringResource(R.string.update_allow_installs), colors.ink)
                    UpdateButton(stringResource(R.string.update_open_settings), onAllowInstalls, "update-allow")
                }
                UpdatePhase.FAILED -> {
                    Note(stringResource(R.string.update_failed), Bricks.urgent)
                    UpdateButton(stringResource(R.string.update), onUpdate, "update-button")
                }
                UpdatePhase.READY -> UpdateButton(stringResource(R.string.update), onUpdate, "update-button")
            }

            screen.fallback?.let { fallback ->
                Text(
                    stringResource(
                        when (fallback) {
                            UpdateFallback.GOOGLE_PLAY -> R.string.update_open_google_play
                            UpdateFallback.DOWNLOAD_PAGE -> R.string.update_open_download_page
                        },
                    ),
                    style = rounded(14f, FontWeight.Bold, colors.inkSoft).merge(TextStyle(textDecoration = TextDecoration.Underline)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onFallback)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("update-fallback"),
                )
            }
        }
    }
}

/**
 * The GitHub copy's last screen, once BRICKS! is on Google Play: why, two numbered
 * steps with a button each, and what happens to the player's game. Plain words only.
 */
@Composable
private fun MoveToPlay(onUninstall: () -> Unit, onGetIt: () -> Unit) {
    val colors = Bricks.colors
    Text(
        stringResource(R.string.update_play_title),
        style = rounded(22f, FontWeight.ExtraBold, colors.ink),
        textAlign = TextAlign.Center,
    )
    Text(
        stringResource(R.string.update_play_why),
        style = rounded(16f, FontWeight.SemiBold, colors.inkSoft),
        textAlign = TextAlign.Center,
    )
    Step(1, stringResource(R.string.update_play_step_uninstall), "play-uninstall", onUninstall)
    Step(2, stringResource(R.string.update_play_step_get), "play-get", onGetIt)
    Text(
        stringResource(R.string.update_play_progress),
        style = rounded(14f, FontWeight.SemiBold, colors.inkSoft),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Step(number: Int, label: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Bricks.playStart.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(num(number), style = rounded(20f, FontWeight.Black, Bricks.playEnd))
        }
        Box(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(Bricks.playStart, Bricks.playEnd)))
                .clickable(onClick = onClick)
                .padding(vertical = 16.dp, horizontal = 12.dp)
                .testTag(tag),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = rounded(17f, FontWeight.Bold, Color.White), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, style = rounded(13f, FontWeight.SemiBold, color), textAlign = TextAlign.Center)
}

/** The Play again button's gradient, as on iOS. */
@Composable
private fun UpdateButton(label: String, onClick: () -> Unit, tag: String) {
    Box(
        Modifier
            .padding(top = 6.dp)
            .widthIn(max = 260.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Bricks.playStart, Bricks.playEnd)))
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = rounded(16f, FontWeight.Bold, Color.White))
    }
}

/** Downloading, with its progress, or waiting on the system installer. */
@Composable
private fun Working(screen: UpdateScreen) {
    val colors = Bricks.colors
    Column(
        Modifier.padding(top = 6.dp).widthIn(max = 260.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val downloading = screen.phase == UpdatePhase.DOWNLOADING
        Text(
            stringResource(if (downloading) R.string.update_downloading else R.string.update_installing),
            style = rounded(14f, FontWeight.Bold, colors.ink),
        )
        val modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).testTag("update-progress")
        val progress = screen.progress
        if (downloading && progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = modifier,
                color = Bricks.playEnd,
                trackColor = colors.emptyCell,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        } else {
            LinearProgressIndicator(modifier = modifier, color = Bricks.playEnd, trackColor = colors.emptyCell, strokeCap = StrokeCap.Round)
        }
    }
}
