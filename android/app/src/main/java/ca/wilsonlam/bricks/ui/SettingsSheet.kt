package ca.wilsonlam.bricks.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.Effects
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.Settings
import ca.wilsonlam.bricks.game.Palette
import kotlinx.coroutines.launch

/** The settings sheet behind the gear icon. Port of SettingsView.swift. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: Settings,
    effects: Effects,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    startWithHowToPlay: Boolean = false,
    /** Opens the worldwide board (closing this sheet); null leaves the row out. */
    onWorldwide: (() -> Unit)? = null,
) {
    val colors = Bricks.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var confirmingReset by rememberSaveable { mutableStateOf(false) }
    var showingHowToPlay by rememberSaveable { mutableStateOf(startWithHowToPlay) }

    fun close() {
        scope.launch { sheet.hide() }.invokeOnCompletion { if (!sheet.isVisible) onDismiss() }
    }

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
                .padding(top = 10.dp, bottom = 20.dp)
                .testTag("settings-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // The handle.
            Box(Modifier.width(38.dp).height(5.dp).background(colors.inkSoft.copy(alpha = 0.4f), RoundedCornerShape(50)))

            Text(stringResource(R.string.settings_c7f73b), style = rounded(22f, FontWeight.Black, colors.ink))

            Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(20.dp))) {
                // How to play leads, so it is the one row that never needs a divider above it.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { effects.hapticTap(); showingHowToPlay = true }
                        .padding(horizontal = 14.dp, vertical = 13.dp)
                        .testTag("how-to-play"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconTile(Icons.AutoMirrored.Filled.Help, hex(0xFFA8C5))
                    RowText(stringResource(R.string.how_to_play), stringResource(R.string.rules_combos_and_power_ups), Modifier.weight(1f))
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkSoft.copy(alpha = 0.6f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Divider()
                ToggleRow(
                    Icons.Filled.AcUnit, Bricks.block(Palette.YEAR_ROUND_COUNT),
                    stringResource(R.string.christmas_theme),
                    stringResource(if (settings.festive) R.string.on else R.string.off),
                    settings.festive, Bricks.block(Palette.YEAR_ROUND_COUNT + 1),
                ) { settings.festive = it }
                if (onWorldwide != null) {
                    Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { effects.hapticTap(); onWorldwide() }
                            .padding(horizontal = 14.dp, vertical = 13.dp)
                            .testTag("settings-worldwide"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconTile(Icons.Filled.Public, hex(0xB39BF0))
                        RowText(stringResource(R.string.worldwide), stringResource(R.string.worldwide_subtitle), Modifier.weight(1f))
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.inkSoft.copy(alpha = 0.6f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Divider()
                ToggleRow(
                    Icons.Filled.DarkMode, hex(0xA6BDF7), stringResource(R.string.dark_mode),
                    stringResource(if (settings.isDark) R.string.dark else R.string.light),
                    settings.isDark, hex(0xA6BDF7),
                ) { settings.isDark = it }
                Divider()
                ToggleRow(
                    if (settings.sounds) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    hex(0xFFB59E), stringResource(R.string.sounds),
                    stringResource(if (settings.sounds) R.string.on else R.string.off),
                    settings.sounds, hex(0xE99A82),
                ) {
                    settings.sounds = it
                    // Play the clear sound when it is switched on, so you hear what you just got.
                    if (it) effects.previewSound()
                }
                // Only a device that can vibrate shows Vibrations.
                if (effects.hapticsSupported) {
                    Divider()
                    ToggleRow(
                        Icons.Filled.Vibration, hex(0xA8E6B8), stringResource(R.string.vibrations),
                        stringResource(if (settings.vibrations) R.string.on else R.string.off),
                        settings.vibrations, hex(0x7FBF93),
                    ) { settings.vibrations = it }
                }
                Divider()
                // Floats a dragged piece above the finger, so the hand doesn't hide it or
                // the square it will land on.
                ToggleRow(
                    Icons.Filled.TouchApp, hex(0xFFB59E), stringResource(R.string.float_pieces),
                    stringResource(if (settings.floatPieces) R.string.above_your_finger else R.string.under_your_finger),
                    settings.floatPieces, hex(0xE99A82),
                ) { settings.floatPieces = it }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.card, RoundedCornerShape(18.dp))
                    .clickable { confirmingReset = true }
                    .padding(vertical = 14.dp)
                    .testTag("reset"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = Bricks.urgent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.reset_game), style = rounded(15f, FontWeight.Bold, Bricks.urgent))
            }

            Text(versionLabel, style = rounded(11f, FontWeight.Medium, colors.inkSoft))
        }
    }

    if (showingHowToPlay) {
        HowToPlaySheet(onDismiss = { showingHowToPlay = false })
    }

    if (confirmingReset) {
        ConfirmNewGame(
            confirmLabel = stringResource(R.string.yes),
            onConfirm = {
                confirmingReset = false
                onReset()
                close()
            },
            onCancel = { confirmingReset = false },
        )
    }
}

/** "Start a new game?" — the board and score go, the power-ups stay. */
@Composable
fun ConfirmNewGame(confirmLabel: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val colors = Bricks.colors
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = colors.card,
        shape = RoundedCornerShape(26.dp),
        title = { Text(stringResource(R.string.start_a_new_game), style = rounded(19f, FontWeight.Black, colors.ink)) },
        text = {
            Text(
                stringResource(R.string.this_board_and_your_score_will_be_lost_your_powe_9ba765),
                style = rounded(15f, FontWeight.Medium, colors.inkSoft),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm")) {
                Text(confirmLabel, style = rounded(16f, FontWeight.ExtraBold, Bricks.urgent))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.cancel), style = rounded(16f, FontWeight.Bold, colors.inkSoft))
            }
        },
    )
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 54.dp)
            .height(1.dp)
            .background(Bricks.colors.chipBorder)
    )
}

@Composable
private fun IconTile(icon: ImageVector, tint: Color) {
    Box(
        Modifier.size(30.dp).background(tint.copy(alpha = 0.22f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun RowText(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val colors = Bricks.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(title, style = rounded(15f, FontWeight.Bold, colors.ink))
        Text(subtitle, style = rounded(12f, FontWeight.Medium, colors.inkSoft))
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTint: Color,
    onChange: (Boolean) -> Unit,
) {
    val colors = Bricks.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(icon, iconTint)
        RowText(title, subtitle, Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.testTag("switch-$title"),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = switchTint,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = colors.emptyCell,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}
