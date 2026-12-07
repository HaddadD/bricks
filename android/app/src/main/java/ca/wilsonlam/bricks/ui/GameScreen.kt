package ca.wilsonlam.bricks.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ca.wilsonlam.bricks.BuildConfig
import ca.wilsonlam.bricks.Effects
import ca.wilsonlam.bricks.Settings
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.DragTargeting
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.Ghost
import ca.wilsonlam.bricks.game.Palette
import ca.wilsonlam.bricks.game.PowerUp
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A number as the current language writes it, the way SwiftUI's `Text("\(n)")` does. */
fun num(n: Int): String = String.format(Locale.getDefault(), "%d", n)

/** Marketing version and build, e.g. "v1.0 (1)". */
val versionLabel: String get() = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

private data class DragInfo(val trayIndex: Int, val finger: Offset)

/** Space between the board and the side column in the wide layout. */
private val WideGutter = 40.dp

/**
 * The game. Port of GameView.swift: it picks its layout from the space it's given, never
 * from the device. Taller than wide stacks header, score and board, then the tray, then
 * the power-ups; wider than tall puts the board on the left with the tray and power-ups
 * in a column beside it.
 */
@Composable
fun GameScreen(
    game: GameSnapshot,
    model: GameModel,
    settings: Settings,
    effects: Effects,
    startWithSettings: Boolean = false,
    games: GamesUi = GamesUi(),
) {
    val colors = Bricks.colors
    val density = LocalDensity.current

    var drag by remember { mutableStateOf<DragInfo?>(null) }
    var gridRect by remember { mutableStateOf(Rect.Zero) }
    var gameRect by remember { mutableStateOf(Rect.Zero) }
    var showingSettings by rememberSaveable { mutableStateOf(startWithSettings) }

    // Back disarms an armed power-up before it leaves the game.
    BackHandler(enabled = game.activePower != null && !showingSettings) { model.cancelPower() }

    val celebration by animateFloatAsState(game.celebrationLevel, tween(700), label = "celebration")

    Box(Modifier.fillMaxSize()) {
        // Background, with the milestone celebration fading out over the next 200 points.
        // Tapping empty space cancels an armed power-up.
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
                .pointerInput(Unit) { detectTapGestures(onTap = { model.cancelPower() }) },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = celebration }
                    .background(Brush.verticalGradient(listOf(Bricks.celebrationTop(game.milestoneTheme), colors.celebrationFoot))),
            )
        }

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .onGloballyPositioned { gameRect = it.boundsInRoot() },
        ) {
            val w = maxWidth.value
            val h = maxHeight.value
            val wide = w > h
            val cell = if (wide) wideCellSize(w, h) else tallCellSize(w, h)
            val cellPx = with(density) { cell.toPx() }

            // Where the dragged piece would land, and the ghost that shows it.
            val piece = drag?.let { game.tray.getOrNull(it.trayIndex) }
            val floating = settings.floatPieces
            val room = max(0f, gameRect.bottom - gridRect.bottom).toDouble()
            val target = if (drag != null && piece != null && gridRect != Rect.Zero) {
                DragTargeting.target(
                    drag!!.finger.x.toDouble(), drag!!.finger.y.toDouble(), piece.shape.rows, piece.shape.cols,
                    gridRect.left.toDouble(), gridRect.top.toDouble(), cellPx.toDouble(),
                    floating, room, gameRect.bottom.toDouble(),
                )
            } else null
            val ghost = if (target != null && piece != null) Ghost.preview(piece, target.row, target.col, model) else null

            val header = @Composable {
                Header(game, games, onTap = { effects.hapticTap() }, onSettings = { effects.hapticTap(); showingSettings = true })
            }
            val boardBlock = @Composable {
                BoardBlock(game, cell, ghost, onTapCell = { r, c -> onBoardTap(model, game, r, c) }) { gridRect = it }
            }
            val tray = @Composable { slotWidth: Dp, vertical: Boolean ->
                Ltr {
                    Tray(
                        game, cell, slotWidth, vertical,
                        draggingIndex = drag?.trayIndex,
                        onDragChanged = { index, at -> drag = DragInfo(index, at) },
                        onDragEnded = { index, completed ->
                            val d = drag
                            val p = game.tray.getOrNull(index)
                            if (completed && d != null && p != null && gridRect != Rect.Zero) {
                                val t = DragTargeting.target(
                                    d.finger.x.toDouble(), d.finger.y.toDouble(), p.shape.rows, p.shape.cols,
                                    gridRect.left.toDouble(), gridRect.top.toDouble(), cellPx.toDouble(),
                                    floating, room, gameRect.bottom.toDouble(),
                                )
                                model.place(index, t.row, t.col)
                            }
                            drag = null
                        },
                        onRotate = { model.rotateTray() },
                        onDragStart = { model.endRotateMode() },
                    )
                }
            }
            val powerUps = @Composable { modifier: Modifier ->
                Ltr { PowerUpBar(game, onTap = { model.tapPowerUp(it) }, modifier) }
            }

            if (wide) {
                val boardWidth = cell * GameModel.SIZE + BoardMetrics.padding(cell) * 2
                val side = max(0f, min(w - boardWidth.value - WideGutter.value - 44f, cell.value * 5.5f)).dp
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(horizontal = 22.dp).padding(top = 4.dp)) { header() }
                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(WideGutter, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        boardBlock()
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            tray(side, true)
                            powerUps(Modifier.width(side))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.padding(horizontal = 22.dp).padding(top = 4.dp)) { header() }
                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))
                    // Nudges the block 12 down, as on iOS.
                    Box(Modifier.padding(top = 12.dp)) { boardBlock() }
                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))
                    tray((w / 3).dp, false)
                    Spacer(Modifier.height(4.dp))
                    Spacer(Modifier.weight(1f))
                    powerUps(Modifier.padding(horizontal = 18.dp).padding(bottom = 6.dp).fillMaxWidth())
                }
            }

            // Banners float in the gap between the header and the score on a phone, or in
            // the header row's empty middle on a wide layout, so the board never moves.
            Banner(game, top = if (wide) 14.dp else 78.dp)

            // The piece being dragged, under the finger or floating above it.
            val d = drag
            if (d != null && piece != null) {
                val gap = BoardMetrics.gap(cell)
                val lift = DragTargeting.lift(cellPx.toDouble(), floating, room, (gameRect.bottom - d.finger.y).toDouble())
                val widthPx = with(density) { (cell * piece.shape.cols - gap).toPx() }
                val heightPx = with(density) { (cell * piece.shape.rows - gap).toPx() }
                // Left-to-right, like the tray it came from: the finger is in raw screen
                // coordinates, which a right-to-left layout must not mirror.
                Ltr {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.absoluteOffset {
                                IntOffset(
                                    (d.finger.x - gameRect.left - widthPx / 2).roundToInt(),
                                    (d.finger.y - gameRect.top - lift - heightPx / 2).roundToInt(),
                                )
                            }
                        ) {
                            PieceView(piece.shape, piece.colorIndex, cell - gap, gap, shadow = colors.shadow)
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = game.isGameOver,
            enter = fadeIn(tween(300, delayMillis = 250)),
            exit = fadeOut(tween(250)),
        ) {
            GameOver(game, games, onPlayAgain = { model.newGame() })
        }
    }

    if (showingSettings) {
        SettingsSheet(
            settings = settings,
            effects = effects,
            onWorldwide = games.onWorldwide?.let { open -> { showingSettings = false; open() } },
            onReset = { model.newGame() },
            onDismiss = { showingSettings = false },
        )
    }
}

/** Board, tray and power-up bar stay left-to-right in every language, as on iOS. */
@Composable
private fun Ltr(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

private fun onBoardTap(model: GameModel, game: GameSnapshot, r: Int, c: Int) {
    if (game.isGameOver) return
    if (game.activePower == PowerUp.HAMMER || game.activePower == PowerUp.BOMB) {
        model.applyTargetedPower(r, c)
    }
}

/** Phones and narrow windows: the board takes about half the height, or the width less 30. */
private fun tallCellSize(w: Float, h: Float): Dp {
    val byWidth = (w - 30f) / GameModel.SIZE
    val byHeight = h * 0.47f / GameModel.SIZE
    return floor(min(byWidth, byHeight)).dp
}

/**
 * The board is 10 cells plus 0.36 cells of padding. Header, score and margins take about
 * 170 of the height; across, the side column wants at least 5 cells (room for five
 * power-up chips) plus the gutter and outer margins.
 */
private fun wideCellSize(w: Float, h: Float): Dp {
    val board = GameModel.SIZE + 0.36f
    val byHeight = (h - 170f) / board
    val byWidth = (w - WideGutter.value - 44f) / (board + 5f)
    return max(1f, floor(min(byHeight, byWidth))).dp
}

@Composable
private fun Header(game: GameSnapshot, games: GamesUi, onTap: () -> Unit, onSettings: () -> Unit) {
    val colors = Bricks.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column {
            Text(
                stringResource(R.string.bricks),
                style = rounded(34f, FontWeight.Black).copy(
                    brush = horizontalRun(Bricks.titleColors, colors.isFestive),
                ),
            )
            Text(
                stringResource(R.string.best_x, game.best),
                style = rounded(13f, FontWeight.SemiBold, colors.inkSoft),
                modifier = Modifier.offset(y = (-4).dp),
            )
        }
        Spacer(Modifier.weight(1f))
        // Where iOS shows its Game Center trophy: Play Games, or signing in to it.
        if (games.available) {
            PlayGamesHeaderButton(games, onTap)
            Spacer(Modifier.width(6.dp))
        }
        val label = stringResource(R.string.settings_c7f73b)
        Box(
            Modifier
                .size(42.dp)
                .background(colors.chip, CircleShape)
                .semantics { contentDescription = label }
                .testTag("settings")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onSettings,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Settings, contentDescription = null, tint = colors.inkSoft, modifier = Modifier.size(22.dp))
        }
    }
}

/** The score centred over the board, the combo off to its side, and the version under the board's corner. */
@Composable
private fun BoardBlock(
    game: GameSnapshot,
    cell: Dp,
    ghost: Ghost?,
    onTapCell: (Int, Int) -> Unit,
    onGrid: (Rect) -> Unit,
) {
    val colors = Bricks.colors
    val boardWidth = cell * GameModel.SIZE + BoardMetrics.padding(cell) * 2
    Column(Modifier.width(boardWidth), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScoreBoard(game)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Ltr {
                Board(game, cell, ghost, onTapCell, onGridPositioned = { onGrid(it.boundsInRoot()) })
            }
            Text(
                versionLabel,
                style = rounded(8f, FontWeight.Medium, colors.versionInk),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/**
 * The running score, centred directly above the board, with the combo streak sitting off
 * to its side. The badge is laid over the row so the score itself stays put.
 */
@Composable
private fun ScoreBoard(game: GameSnapshot) {
    val colors = Bricks.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AnimatedContent(
            targetState = game.score,
            transitionSpec = {
                val up = targetState > initialState
                (slideInVertically(tween(220)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(220))) togetherWith
                    (slideOutVertically(tween(220)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(160)))
            },
            label = "score",
        ) { score ->
            Text(num(score), style = rounded(42f, FontWeight.ExtraBold, colors.ink), modifier = Modifier.testTag("score"))
        }

        AnimatedVisibility(
            visible = game.combo >= 2,
            enter = scaleIn(spring(dampingRatio = 0.6f), initialScale = 0.5f) + fadeIn(),
            exit = scaleOut(targetScale = 0.5f) + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
        ) {
            // A new badge per step, so each one pops in rather than quietly renumbering.
            AnimatedContent(
                targetState = game.combo to game.comboFlared,
                transitionSpec = {
                    scaleIn(spring(dampingRatio = 0.6f), initialScale = 0.5f) + fadeIn() togetherWith fadeOut(tween(90))
                },
                label = "combo",
            ) { (combo, flared) ->
                if (combo >= 2) ComboBadge(combo, flared)
            }
        }
    }
}

/**
 * One clear is not a combo; the badge appears on the second in a row. Every fifth one
 * turns the board rainbow, and the badge wears the same rainbow to say so.
 */
@Composable
private fun ComboBadge(combo: Int, rainbow: Boolean) {
    val colors = Bricks.colors
    val fill = if (rainbow) {
        Brush.horizontalGradient((0 until 5).map {
            Bricks.block(if (colors.isFestive) Palette.festiveIndex(0, it) else Palette.rainbowIndex(0, it * 2))
        })
    } else {
        Brush.horizontalGradient(listOf(colors.gift, colors.gift))
    }
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .graphicsLayer { val s = if (rainbow) 1.1f else 1f; scaleX = s; scaleY = s }
            .shadow(5.dp, shape, ambientColor = colors.gift, spotColor = colors.gift)
            .background(fill, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
        Text(stringResource(R.string.combo_x, combo), style = rounded(13f, FontWeight.ExtraBold, Color.White))
    }
}

/**
 * A message capsule in the same filled look the combo badge wears: white type on the
 * tint. Anything to do with a power-up is filled in that power-up's own colour.
 */
@Composable
private fun Banner(game: GameSnapshot, top: Dp) {
    val colors = Bricks.colors
    val hint = game.hint
    val toast = if (game.activePower == null) game.toast else null
    val text: String? = hint?.text() ?: toast?.text()
    val festive = colors.isFestive
    val plain = Bricks.bannerTint
    val tint = when {
        hint != null -> game.activePower?.bannerTint(festive) ?: plain
        toast != null -> game.toastPower?.bannerTint(festive) ?: plain
        else -> plain
    }
    val last = remember { arrayOf<Pair<String, Color>?>(null) }
    if (text != null) last[0] = text to tint
    val shown = last[0]

    Box(Modifier.fillMaxWidth().padding(top = top), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = text != null,
            enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(300)) { -it } + fadeOut(tween(300)),
        ) {
            if (shown != null) {
                val shape = RoundedCornerShape(50)
                Text(
                    shown.first,
                    style = rounded(14f, FontWeight.ExtraBold, Color.White),
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .shadow(8.dp, shape, ambientColor = shown.second, spotColor = shown.second)
                        .background(shown.second, shape)
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                        .testTag("banner"),
                )
            }
        }
    }
}
