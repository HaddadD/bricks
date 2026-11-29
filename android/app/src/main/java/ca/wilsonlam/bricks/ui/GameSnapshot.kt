package ca.wilsonlam.bricks.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import ca.wilsonlam.bricks.R
import ca.wilsonlam.bricks.game.Cell
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.GridPoint
import ca.wilsonlam.bricks.game.Hint
import ca.wilsonlam.bricks.game.PowerUp
import ca.wilsonlam.bricks.game.Toast
import ca.wilsonlam.bricks.game.TrayPiece

/**
 * Everything the screen draws, copied out of the model after each change. Compose
 * compares these by value, so a part of the screen redraws only when what it shows
 * changed; actions still go straight to the model.
 */
@Immutable
data class GameSnapshot(
    val board: List<List<Cell>>,
    val tray: List<TrayPiece?>,
    /** Whether each tray piece fits anywhere; one that doesn't is drawn faded. */
    val trayPlayable: List<Boolean>,
    val score: Int,
    val best: Int,
    val counts: Map<PowerUp, Int>,
    val isGameOver: Boolean,
    val combo: Int,
    val comboFlared: Boolean,
    val milestoneTheme: Int?,
    val celebrationLevel: Float,
    val clearing: Set<GridPoint>,
    val blasting: Set<GridPoint>,
    val activePower: PowerUp?,
    val bombAim: GridPoint?,
    /** Whether the aimed bomb has anything under it, so the tick shows. */
    val bombArmed: Boolean,
    val toast: Toast?,
    val toastPower: PowerUp?,
    val hint: Hint?,
) {
    fun count(power: PowerUp) = counts[power] ?: 0

    companion object {
        fun of(m: GameModel) = GameSnapshot(
            board = m.board,
            tray = m.tray,
            trayPlayable = m.tray.map { it != null && m.canPlaceAnywhere(it.shape) },
            score = m.score,
            best = m.best,
            counts = PowerUp.entries.associateWith { m.count(it) },
            isGameOver = m.isGameOver,
            combo = m.combo,
            comboFlared = m.comboFlared,
            milestoneTheme = m.milestoneTheme,
            celebrationLevel = m.celebrationLevel.toFloat(),
            clearing = m.clearing,
            blasting = m.blasting,
            activePower = m.activePower,
            bombAim = m.bombAim,
            bombArmed = m.bombAim?.let { m.bombBlast(it.r, it.c).isNotEmpty() } ?: false,
            toast = m.toast,
            toastPower = m.toastPower,
            hint = m.powerHint,
        )
    }
}

@Composable
fun PowerUp.title(): String = stringResource(
    when (this) {
        PowerUp.HAMMER -> R.string.hammer
        PowerUp.BOMB -> R.string.bomb
        PowerUp.SHUFFLE -> R.string.shuffle
        PowerUp.ROTATE -> R.string.rotate
        PowerUp.UNDO -> R.string.undo
    }
)

/** One line on what it does, for the how-to-play deck. */
@Composable
fun PowerUp.summary(): String = stringResource(
    when (this) {
        PowerUp.HAMMER -> R.string.smash_a_single_brick
        PowerUp.BOMB -> R.string.clear_a_3_3_area_aim_it_then_confirm
        PowerUp.SHUFFLE -> R.string.deal_three_new_pieces
        PowerUp.ROTATE -> R.string.turn_all_three_pieces_a_quarter_turn_as_often_as_f6c09f
        PowerUp.UNDO -> R.string.rewind_your_last_move_the_pieces_you_were_holdin_9fb87b
    }
)

@Composable
fun Hint.text(): String = stringResource(
    when (this) {
        Hint.HAMMER_TARGET -> R.string.tap_a_brick_to_smash_it
        Hint.BOMB_TARGET -> R.string.tap_where_you_want_the_3_3_blast
        Hint.ROTATE_TARGET -> R.string.tap_to_turn_all_three_drag_a_piece_when_done
        Hint.BOMB_CONFIRM -> R.string.tap_the_tick_to_set_it_off
    }
)

@Composable
fun Toast.text(): String = when (this) {
    is Toast.Points -> stringResource(R.string.x_pts_630ddc, award)
    is Toast.Milestone -> stringResource(R.string.x_pts_f55dce, points)
    Toast.GiftAppeared -> stringResource(R.string.a_gift_appeared)
    Toast.Bonus -> stringResource(R.string.s_100_bonus)
    is Toast.PowerUpWon -> stringResource(R.string.x_1, power.title())
    Toast.Shuffled -> stringResource(R.string.pieces_shuffled)
    Toast.NothingToUndo -> stringResource(R.string.nothing_to_undo)
    Toast.MoveUndone -> stringResource(R.string.move_undone)
}
