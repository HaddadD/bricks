package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

@Serializable
data class Cell(
    val colorIndex: Int? = null,
    /** Moves a gift has left before it expires. `null` means there is no gift here. */
    val giftMovesLeft: Int? = null,
) {
    val isFilled: Boolean get() = colorIndex != null
    val hasGift: Boolean get() = giftMovesLeft != null
}

/** Everything needed to rewind one move. */
private class Snapshot(
    val board: List<List<Cell>>,
    val tray: List<TrayPiece?>,
    val score: Int,
    val giftThreshold: Int,
    val pendingGift: Boolean,
    val combo: Int,
    /**
     * The deal this move's placement emptied the tray into, if it emptied it. Rewinding
     * puts that deal back in the deck so it comes round again, rather than letting the
     * undo roll a fresh one.
     */
    var dealt: List<TrayPiece?>? = null,
)

/** The whole run, so closing the app doesn't cost a game. Mirrors `SavedGame` on iOS. */
@Serializable
internal data class SavedGame(
    val board: List<List<Cell>>,
    val tray: List<TrayPiece?>,
    val score: Int,
    val powerUps: Map<String, Int>,
    val giftThreshold: Int,
    val pendingGift: Boolean,
    val isGameOver: Boolean,
    val milestoneScore: Int? = null,
    val milestoneTheme: Int? = null,
    val combo: Int? = null,
    /** The worldwide board's counters for this game; null in saves from before 1.2. */
    val run: RunStats? = null,
)

/**
 * The rules of BRICKS!: board, scoring, clears, gifts, power-ups and game over. A line-by-
 * line port of GameModel.swift, with no Android in it: the store, the clock, the random
 * source and the sounds are handed in, so the JVM tests can drive it headlessly.
 *
 * Every change calls [onChange], which is how the Compose UI knows to redraw.
 */
class GameModel(
    private val store: KeyValueStore,
    private val scheduler: Scheduler,
    private val random: Random = Random.Default,
    var effects: GameEffects = object : GameEffects {},
    /** The wall clock, in milliseconds, for stamping saves. */
    private val now: () -> Long = System::currentTimeMillis,
    /** Makes a game's id for the worldwide board. */
    private val newGameId: () -> String = { java.util.UUID.randomUUID().toString().uppercase() },
) {
    companion object {
        const val SIZE = 10
        /** Moves a gift survives on the board before it expires. */
        const val GIFT_LIFESPAN = 10
        /** Points between background celebrations. */
        const val MILESTONE_STEP = 1000
        /** Points over which the celebration fades back to the normal background. */
        const val MILESTONE_FADE = 200
        /** Multiplier applied when a single placement clears more than one line. */
        const val MULTI_CLEAR_BONUS = 1.5
        /** Lines in one placement that repaint the survivors as a rainbow rather than one colour. */
        const val RAINBOW_LINES = 5
        /** Every this many combos the board goes rainbow — at 5, 10, 15 and so on. */
        const val COMBO_RAINBOW = 5

        /** How long a clear plays before the cells empty, as on iOS. */
        const val CLEAR_DELAY_MS = 240L
        const val FLASH_DELAY_MS = 180L
        const val TOAST_MS = 1900L

        const val BEST_KEY = "bricks.bestScore"
        const val SAVE_KEY = "bricks.savedGame"
        const val SAVED_AT_KEY = "bricks.savedAt"

        /** The longest gap between two actions that counts as play time (the rest is a break). */
        const val MAX_IDLE_MS = 120_000L

        private val json = Json { ignoreUnknownKeys = true }

        private fun emptyBoard() = List(SIZE) { List(SIZE) { Cell() } }
    }

    // MARK: - State the UI reads

    var board: List<List<Cell>> = emptyBoard(); private set
    var tray: List<TrayPiece?> = List(3) { TrayPiece.random(random) }; private set
    var score: Int = 0; private set
    var best: Int = store.getInt(BEST_KEY, 0); private set
    private val powerUps = PowerUp.entries.associateWith { 0 }.toMutableMap()
    var isGameOver: Boolean = false; private set

    /**
     * Placements in a row that have cleared something. One clear is not a combo yet — it
     * takes a second clear on the very next placement for the streak to start, so nothing
     * is shown below 2. Any placement that clears nothing drops it to 0.
     */
    var combo: Int = 0; private set

    /**
     * True while the badge is showing the step that went through a multiple of five — the
     * one that put the rainbow on the board.
     */
    var comboFlared: Boolean = false; private set

    /** Score at which the most recent milestone fired; null before the first one. */
    var milestoneScore: Int? = null; private set
    /** Which celebration background that milestone drew. */
    var milestoneTheme: Int? = null; private set

    /** Cells currently playing the clear animation. */
    var clearing: Set<GridPoint> = emptySet(); private set
    /** Cells briefly flashed by the bomb / hammer. */
    var blasting: Set<GridPoint> = emptySet(); private set

    var activePower: PowerUp? = null
        set(value) { field = value; changed() }

    /**
     * Where the bomb is pointed, once it has been aimed but not yet set off. The bomb takes
     * two taps — one to aim, one to confirm — since nine bricks are a lot to lose to a fat
     * finger.
     */
    var bombAim: GridPoint? = null; private set

    /** Short-lived banner shown when a gift is collected or a power-up fires. */
    var toast: Toast? = null; private set
    /** Set when the toast is about a particular power-up, so it can be tinted in its colour. */
    var toastPower: PowerUp? = null; private set

    /** Bumped on every change; the UI keys its redraws off it. */
    var version: Long = 0; private set
    var onChange: (() -> Unit)? = null

    /** Hears everything achievements would be measured on. */
    var onEvent: ((GameEvent) -> Unit)? = null

    /**
     * Hears every save, so Saved Games can carry it to the player's other devices (and
     * to this one after a reinstall). Port of `onSaved` on iOS.
     */
    var onSaved: ((data: String, savedAt: Long) -> Unit)? = null

    /**
     * Hears each game as it ends — game over, or abandoned for a new one with moves made —
     * once per game, for the worldwide board.
     */
    var onProgress: ((FinishedGame) -> Unit)? = null
    var onFinished: ((FinishedGame) -> Unit)? = null

    /** The worldwide board's counters for the game in progress; null for a game started before them. */
    var run: RunStats? = null; private set

    private var undoStack: Snapshot? = null
    /** A deal an undo took back off the tray, waiting to be handed out again. */
    private var nextDeal: List<TrayPiece?>? = null
    private var giftThreshold: Int = random.nextInt(280, 321)
    /** Set when a gift was earned but the board had nowhere to put it. */
    private var pendingGift = false
    /** True once the armed rotate session has actually spent its charge. */
    private var rotateCharged = false
    private var toastToken = 0
    /**
     * Bumped whenever the board is swapped for another one (a new game, a game adopted from
     * Saved Games). A clear or blast scheduled before the swap checks it and does nothing,
     * rather than emptying cells and adding points on a board it was never part of.
     */
    private var generation = 0

    /** True while a clear or a blast is still settling: the board is about to change under you. */
    val isSettling: Boolean get() = clearing.isNotEmpty() || blasting.isNotEmpty()

    init {
        // A first launch, or a save this build can't read, starts on a fresh board, so its
        // counters start with it too.
        if (!restore()) run = RunStats(gameId = newGameId(), lastActionAt = now())
    }

    private fun changed() {
        version++
        onChange?.invoke()
    }

    private fun setCell(r: Int, c: Int, cell: Cell) {
        board = board.mapIndexed { row, cells ->
            if (row != r) cells else cells.mapIndexed { col, old -> if (col == c) cell else old }
        }
    }

    private fun updateBoard(transform: (Array<Array<Cell>>) -> Unit) {
        val grid = Array(SIZE) { r -> Array(SIZE) { c -> board[r][c] } }
        transform(grid)
        board = grid.map { it.toList() }
    }

    /**
     * Puts the board back to pastels when Christmas is switched off.
     *
     * Only holly and pine are touched. No piece is ever dealt in them, so a brick wearing
     * one can only have come from a festive repaint, and the rainbow bands are what a
     * classic repaint would have left in its place. Switching the theme *on* does nothing
     * here and waits for the next clear: a pastel brick may be wearing its own piece's
     * family colour, and recolouring the lot would throw away which piece went where.
     *
     * Takes the flag rather than reading `Palette.festive` so the caller can hand over
     * the value it is switching to, whatever order the mirror is written in.
     */
    fun retheme(festive: Boolean) {
        if (festive) return
        var moved = false
        updateBoard { grid ->
            for (r in 0 until SIZE) for (c in 0 until SIZE) {
                val colour = grid[r][c].colorIndex ?: continue
                if (!Palette.isFestive(colour)) continue
                grid[r][c] = grid[r][c].copy(colorIndex = Palette.rainbowIndex(r, c))
                moved = true
            }
        }
        if (!moved) return
        persist()
        changed()
    }

    fun newGame() {
        // An abandoned game still counts, as it does on the Play Games leaderboards.
        finishRun()
        onEvent?.invoke(GameEvent.NewGame)
        generation++
        val t = now()
        run = RunStats(gameId = newGameId(), lastActionAt = t)
        board = emptyBoard()
        tray = dealTray()
        score = 0
        combo = 0
        comboFlared = false
        isGameOver = false
        clearing = emptySet()
        blasting = emptySet()
        activePower = null
        bombAim = null
        // Power-ups deliberately survive into the next game.
        undoStack = null
        nextDeal = null
        pendingGift = false
        milestoneScore = null
        milestoneTheme = null
        giftThreshold = random.nextInt(280, 321)
        persist()
        changed()
    }

    // MARK: - Saving the run in progress

    private fun persist() {
        val save = SavedGame(
            board = board,
            tray = tray,
            score = score,
            powerUps = powerUps.mapKeys { it.key.rawValue },
            giftThreshold = giftThreshold,
            pendingGift = pendingGift,
            isGameOver = isGameOver,
            milestoneScore = milestoneScore,
            milestoneTheme = milestoneTheme,
            combo = combo,
            run = run,
        )
        val data = json.encodeToString(save)
        val stamp = now()
        store.putString(SAVE_KEY, data)
        store.putLong(SAVED_AT_KEY, stamp)
        onSaved?.invoke(data, stamp)
    }

    /** The game as last saved, in the form [adopt] takes. */
    val savedGame: String? get() = store.getString(SAVE_KEY)

    /**
     * When this device last saved the game, in milliseconds; 0 before its first save, so
     * a fresh install counts as older than any game saved anywhere else.
     */
    val savedAt: Long get() = if (store.getString(SAVE_KEY) == null) 0L else store.getLong(SAVED_AT_KEY, 0L)

    /**
     * Carries on with a game saved on another device (or before a reinstall) if it was
     * saved after this one, and keeps the better of the two best scores. Returns whether
     * the game was taken over. Port of `adopt` in GameModel.swift. [force] takes the game
     * whatever its time: a fresh install's first look at Saved Games.
     */
    fun adopt(data: String, otherSavedAt: Long, otherBest: Int, force: Boolean = false): Boolean {
        var changedBest = false
        if (otherBest > best) {
            best = otherBest
            store.putInt(BEST_KEY, best)
            changedBest = true
        }
        val save = if (force || otherSavedAt > savedAt) decode(data) else null
        if (save == null) {
            if (changedBest) changed()
            return false
        }
        apply(save)
        generation++
        activePower = null
        bombAim = null
        clearing = emptySet()
        blasting = emptySet()
        undoStack = null
        nextDeal = null
        comboFlared = false
        store.putString(SAVE_KEY, data)
        store.putLong(SAVED_AT_KEY, otherSavedAt)
        changed()
        return true
    }

    /**
     * Reloads the last run, returning whether there was one. A save this build can't read
     * simply starts a fresh game.
     */
    private fun restore(): Boolean {
        val data = store.getString(SAVE_KEY) ?: return false
        val save = decode(data) ?: return false
        apply(save)
        return true
    }

    private fun decode(data: String): SavedGame? {
        val save = try {
            json.decodeFromString<SavedGame>(data)
        } catch (e: Exception) {
            return null
        }
        if (save.board.size != SIZE || save.board.any { it.size != SIZE } || save.tray.size != 3) return null
        if (save.tray.any { it != null && it.shape.cellCount == 0 }) return null
        return save
    }

    private fun apply(save: SavedGame) {
        board = save.board
        tray = save.tray
        score = save.score
        giftThreshold = save.giftThreshold
        pendingGift = save.pendingGift
        isGameOver = save.isGameOver
        milestoneScore = save.milestoneScore
        milestoneTheme = save.milestoneTheme
        combo = save.combo ?: 0
        run = save.run
        for (power in PowerUp.entries) powerUps[power] = 0
        for ((raw, count) in save.powerUps) {
            val power = PowerUp.fromRaw(raw) ?: continue
            powerUps[power] = min(count, PowerUp.MAX_PER_TYPE)
        }
    }

    // MARK: - Dealing

    /**
     * The deal an undo put back, if there is one, otherwise a fresh one.
     *
     * Rewinding a move hands its deal back to the deck so that replaying the move gives
     * you the same three pieces — undo is a rewind, not a reroll. The held deal is dropped
     * if the board has since changed enough that none of it fits, since the promise that a
     * deal always contains a playable piece outranks it.
     */
    private fun heldOrFreshDeal(): List<TrayPiece?> {
        val held = nextDeal
        nextDeal = null
        if (held != null && held.filterNotNull().any { canPlaceAnywhere(it.shape) }) return held
        return dealTray()
    }

    /**
     * Deals three pieces, guaranteeing at least one of them fits the board as it stands.
     * Being handed three dead pieces is never the thing that ends a game.
     *
     * There is always some shape that fits: a board with no empty square at all would have
     * completed every row and column and cleared itself, so a 1x1 always has somewhere to go.
     */
    private fun dealTray(): List<TrayPiece?> {
        val deal = MutableList<TrayPiece?>(3) { TrayPiece.random(random) }
        if (deal.any { canPlaceAnywhere(it!!.shape) }) return deal

        val fitting = Shape.all.filter { canPlaceAnywhere(it) }
        val rescue = fitting.randomOrNull(random)
        if (rescue != null) deal[random.nextInt(deal.size)] = TrayPiece(shape = rescue)
        return deal
    }

    // MARK: - Placement

    fun canPlace(shape: Shape, row: Int, col: Int): Boolean {
        for (p in shape.points) {
            val r = row + p.r
            val c = col + p.c
            if (r < 0 || r >= SIZE || c < 0 || c >= SIZE) return false
            if (board[r][c].isFilled) return false
        }
        return true
    }

    fun canPlaceAnywhere(shape: Shape): Boolean {
        for (r in 0 until SIZE) for (c in 0 until SIZE) if (canPlace(shape, r, c)) return true
        return false
    }

    private val hasAnyMove: Boolean get() = tray.filterNotNull().any { canPlaceAnywhere(it.shape) }

    /** Drops a tray piece onto the board. Returns false if the position is illegal. */
    fun place(trayIndex: Int, row: Int, col: Int): Boolean {
        if (trayIndex !in tray.indices) return false
        val piece = tray[trayIndex] ?: return false
        // The lines a clear is emptying are still full until it finishes, so a piece placed
        // now would find them again and score them twice.
        if (isSettling) return false
        if (!canPlace(piece.shape, row, col)) return false

        undoStack = Snapshot(board, tray, score, giftThreshold, pendingGift, combo)
        // Counted here, and never rewound by an undo: the board's limits depend on it.
        run = run?.let { ticked(it).copy(moves = it.moves + 1) }

        updateBoard { grid ->
            for (p in piece.shape.points) {
                val old = grid[row + p.r][col + p.c]
                grid[row + p.r][col + p.c] = old.copy(colorIndex = piece.colorIndex)
            }
        }
        score += piece.shape.cellCount
        tray = tray.toMutableList().also { it[trayIndex] = null }
        // Playing a piece settles it: a bomb left half-aimed is no longer pointed at the
        // board it was aimed at.
        bombAim = null

        effects.hapticTap()
        effects.place()
        onEvent?.invoke(GameEvent.Placed(piece.shape.family))
        changed()
        resolveClears(piece.shape.cellCount)
        return true
    }

    // MARK: - Line clearing

    private fun resolveClears(placedCells: Int) {
        val fullRows = (0 until SIZE).filter { r -> board[r].all { it.isFilled } }
        val fullCols = (0 until SIZE).filter { c -> (0 until SIZE).all { board[it][c].isFilled } }

        if (fullRows.isEmpty() && fullCols.isEmpty()) {
            onEvent?.invoke(GameEvent.Missed)
            // A placement that clears nothing ends the streak.
            combo = 0
            comboFlared = false
            finishTurn()
            return
        }
        val filled = board.sumOf { row -> row.count { it.isFilled } }

        val cells = LinkedHashSet<GridPoint>()
        for (r in fullRows) for (c in 0 until SIZE) cells.add(GridPoint(r, c))
        for (c in fullCols) for (r in 0 until SIZE) cells.add(GridPoint(r, c))

        // Any gift sitting in a cleared line is earned.
        val giftsWon = cells.count { board[it.r][it.c].hasGift }
        val lines = fullRows.size + fullCols.size
        run = run?.let { it.copy(lines = it.lines + lines) }

        // Clearing more than one line in a single placement is worth 1.5x the cells it
        // clears. It applies to that clear alone — the next one starts from scratch.
        val cleared = cells.size
        val award = if (lines > 1) DragTargeting.roundHalfAway(cleared * MULTI_CLEAR_BONUS).toInt() else cleared

        clearing = cells
        effects.hapticClear(lines)
        effects.lineClear()
        changed()

        val gen = generation
        scheduler.after(CLEAR_DELAY_MS) {
            if (gen != generation) return@after
            updateBoard { grid -> for (p in cells) grid[p.r][p.c] = Cell() }
            clearing = emptySet()
            score += award
            onEvent?.invoke(
                GameEvent.Cleared(
                    rows = fullRows.size, cols = fullCols.size, gifts = giftsWon, filled = filled,
                    emptied = board.none { row -> row.any { it.isFilled } }, points = placedCells + award,
                )
            )
            // Every line counts, so breaking three at once moves the streak on three.
            val before = combo
            combo += lines

            // Either a big break or every fifth combo turns the board rainbow; a smaller
            // multi-line break settles it on one colour. Passing a multiple of five counts,
            // not just landing on one — a three-line break that takes the streak from 4 to 7
            // has gone through 5.
            val streak = combo / COMBO_RAINBOW > before / COMBO_RAINBOW
            comboFlared = streak
            if (streak || lines > 1) repaintSurvivors(rainbow = streak || lines >= RAINBOW_LINES)
            if (lines > 1) showToast(Toast.Points(award))
            repeat(giftsWon) { awardGift() }
            finishTurn()
        }
    }

    /**
     * Repaints every brick still standing: diagonal rainbow bands after a five-line break
     * or every fifth combo, otherwise one random colour.
     *
     * With Christmas on, every repaint lays red and green bands instead — whichever of
     * the two it would otherwise have been. The set of things that trigger a repaint is
     * unchanged; what changes is what a repaint paints.
     *
     * Only the board is repainted. Tray pieces keep their family colour, so you can still
     * tell a four-bar from a five-bar while the board is all one shade.
     */
    private fun repaintSurvivors(rainbow: Boolean) {
        val standing = ArrayList<GridPoint>()
        for (r in 0 until SIZE) for (c in 0 until SIZE) if (board[r][c].isFilled) standing.add(GridPoint(r, c))
        if (standing.isEmpty()) return

        if (Palette.festive) {
            updateBoard { grid ->
                for (p in standing) grid[p.r][p.c] = grid[p.r][p.c].copy(colorIndex = Palette.festiveIndex(p.r, p.c))
            }
            return
        }

        if (rainbow) {
            updateBoard { grid ->
                for (p in standing) grid[p.r][p.c] = grid[p.r][p.c].copy(colorIndex = Palette.rainbowIndex(p.r, p.c))
            }
            return
        }

        // If the board is already a single colour — which it is after any earlier
        // multi-clear — draw a different one so the repaint is visible.
        val present = standing.mapNotNull { board[it.r][it.c].colorIndex }.toSet()
        val colour = Palette.randomBlock(if (present.size == 1) present.first() else null, random)
        updateBoard { grid -> for (p in standing) grid[p.r][p.c] = grid[p.r][p.c].copy(colorIndex = colour) }
    }

    /** Refills the tray when empty, spawns gifts, and checks for game over. */
    private fun finishTurn() {
        if (tray.all { it == null }) {
            val deal = heldOrFreshDeal()
            tray = deal
            // Remember what this turn dealt, so undoing it can hand the same three pieces
            // back rather than drawing new ones.
            undoStack?.dealt = deal
        }

        if (score > best) {
            best = score
            store.putInt(BEST_KEY, best)
        }

        checkMilestone()
        ageGifts()
        maybeSpawnGift()
        onEvent?.invoke(GameEvent.Score(score))

        if (!hasAnyMove) {
            if (!isGameOver) effects.gameOver()
            isGameOver = true
            onEvent?.invoke(GameEvent.GameOver)
            finishRun()
        } else {
            run?.takeIf { !it.reported && it.moves > 0 }?.let { onProgress?.invoke(snapshot(it)) }
        }

        persist()
        changed()
    }

    // MARK: - The worldwide board's counters

    /** [r] with the time since its last action added, a long break counting as [MAX_IDLE_MS]. */
    private fun ticked(r: RunStats): RunStats {
        val t = now()
        val gap = (t - r.lastActionAt).coerceIn(0L, MAX_IDLE_MS)
        return r.copy(activeMillis = r.activeMillis + gap, lastActionAt = t)
    }

    /** Hands the game to [onFinished], once, if it has moves and its counters started with it. */
    private fun finishRun() {
        val r = run ?: return
        if (r.reported || r.moves == 0) return
        val done = ticked(r).copy(reported = true)
        run = done
        onFinished?.invoke(snapshot(done))
    }

    private fun snapshot(stats: RunStats) = FinishedGame(
        gameId = stats.gameId, score = score, lines = stats.lines, moves = stats.moves,
        durationSeconds = stats.activeMillis / 1000, endedAt = now() / 1000,
    )

    // MARK: - Milestones

    /**
     * 1 immediately after a milestone, easing to 0 once [MILESTONE_FADE] more points have
     * been scored. The background reads this to blend the celebration away.
     */
    val celebrationLevel: Double
        get() {
            val from = milestoneScore ?: return 0.0
            val progress = (score - from).toDouble() / MILESTONE_FADE
            return min(1.0, max(0.0, 1 - progress))
        }

    /** Fires each time the score passes another whole [MILESTONE_STEP]. */
    private fun checkMilestone() {
        val alreadyFired = (milestoneScore ?: 0) / MILESTONE_STEP
        val reached = score / MILESTONE_STEP
        if (reached <= alreadyFired) return

        // Draw a different background from the one the last milestone used.
        val choices = (0 until Palette.celebrationCount).filter { it != milestoneTheme }
        val picked = choices.randomOrNull(random) ?: 0

        milestoneScore = score
        milestoneTheme = picked
        showToast(Toast.Milestone(reached * MILESTONE_STEP))
        effects.hapticReward()
        onEvent?.invoke(GameEvent.Celebration(picked))
        effects.milestone()
    }

    // MARK: - Gifts

    /** Every ~300 points a gift appears on an unclaimed square. */
    private fun maybeSpawnGift() {
        if (!pendingGift && score < giftThreshold) return

        val empties = ArrayList<GridPoint>()
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            if (!board[r][c].isFilled && !board[r][c].hasGift) empties.add(GridPoint(r, c))
        }

        val spot = empties.randomOrNull(random)
        if (spot == null) {
            // Nowhere to put it right now — try again after the next move.
            pendingGift = true
            if (score >= giftThreshold) giftThreshold = score + random.nextInt(280, 321)
            return
        }

        setCell(spot.r, spot.c, board[spot.r][spot.c].copy(giftMovesLeft = GIFT_LIFESPAN))
        if (score >= giftThreshold) giftThreshold = score + random.nextInt(280, 321)
        pendingGift = false
        showToast(Toast.GiftAppeared)
    }

    /**
     * Ticks every gift down one move, clearing any that run out. Expiry is silent — the
     * countdown on the badge has already been saying it for ten moves.
     */
    private fun ageGifts() {
        updateBoard { grid ->
            for (r in 0 until SIZE) for (c in 0 until SIZE) {
                val left = grid[r][c].giftMovesLeft ?: continue
                grid[r][c] = grid[r][c].copy(giftMovesLeft = if (left <= 1) null else left - 1)
            }
        }
    }

    /** Grants one random power-up, respecting the cap of 5 per type. */
    private fun awardGift() {
        val available = PowerUp.entries.filter { count(it) < PowerUp.MAX_PER_TYPE }
        val won = available.randomOrNull(random)
        if (won == null) {
            score += 100
            showToast(Toast.Bonus)
            effects.hapticReward()
            onEvent?.invoke(GameEvent.GiftClaimed(PowerUp.entries.map { count(it) }))
            return
        }
        powerUps[won] = count(won) + 1
        showToast(Toast.PowerUpWon(won), won)
        effects.hapticReward()
        onEvent?.invoke(GameEvent.GiftClaimed(PowerUp.entries.map { count(it) }))
        effects.powerUp()
    }

    // MARK: - Power-ups

    fun count(power: PowerUp): Int = powerUps[power] ?: 0

    fun tapPowerUp(power: PowerUp) {
        // A lost game is lost: power-ups keep for the next one instead.
        if (isGameOver || count(power) <= 0) return

        if (activePower == power) {
            cancelPower()
            return
        }

        if (power.isInstant) {
            when (power) {
                PowerUp.SHUFFLE -> applyShuffle()
                PowerUp.UNDO -> applyUndo()
                else -> Unit
            }
        } else {
            rotateCharged = false
            bombAim = null
            activePower = power
        }
    }

    /**
     * What the banner says for whatever is armed. The bomb has two steps, so it has two
     * things to say.
     */
    val powerHint: Hint?
        get() {
            val power = activePower ?: return null
            if (power == PowerUp.BOMB && bombAim != null) return Hint.BOMB_CONFIRM
            return power.targetHint
        }

    /**
     * Spends one charge. Every power-up but Rotate goes through here, so this is where the
     * sound of using one lives; Rotate charges itself on its first turn instead.
     */
    private fun consume(power: PowerUp) {
        effects.powerUp()
        powerUps[power] = max(0, count(power) - 1)
        bombAim = null
        activePower = null
    }

    private fun applyShuffle() {
        consume(PowerUp.SHUFFLE)
        onEvent?.invoke(GameEvent.UsedPowerUp(PowerUp.SHUFFLE.rawValue, 0))
        // Asking for new pieces throws away a deal an undo was holding back, which is the
        // whole point of asking.
        nextDeal = null
        tray = dealTray()
        effects.hapticTap()
        showToast(Toast.Shuffled, PowerUp.SHUFFLE)
        recheckGameOver()
    }

    private fun applyUndo() {
        // A clear or a blast still settling finishes by writing into the board a fraction
        // of a second from now, which would land on top of whatever this puts back.
        // Nothing is spent, so the next tap works.
        if (clearing.isNotEmpty() || blasting.isNotEmpty()) return

        val snap = undoStack
        if (snap == null) {
            showToast(Toast.NothingToUndo, PowerUp.UNDO)
            return
        }
        consume(PowerUp.UNDO)
        onEvent?.invoke(GameEvent.UsedPowerUp(PowerUp.UNDO.rawValue, 0))
        board = snap.board
        tray = snap.tray
        score = snap.score
        combo = snap.combo
        // Whether the step being rewound to was itself a rainbow one is not worth
        // tracking; the badge simply stops flaring.
        comboFlared = false
        clearing = emptySet()
        giftThreshold = snap.giftThreshold
        pendingGift = snap.pendingGift
        // If the move being rewound emptied the tray, the deal it drew is put back and
        // comes round again on the next refill.
        nextDeal = snap.dealt
        undoStack = null
        effects.hapticTap()
        onEvent?.invoke(GameEvent.Score(score))
        showToast(Toast.MoveUndone, PowerUp.UNDO)
        recheckGameOver()
    }

    /** Handles a board tap while Hammer or Bomb is armed. */
    fun applyTargetedPower(row: Int, col: Int) {
        // A blast landing while a clear settles would flash bricks the clear is already
        // taking; nothing is spent, so the next tap works.
        if (isGameOver || isSettling) return
        val power = activePower ?: return

        when (power) {
            PowerUp.HAMMER -> {
                if (!board[row][col].isFilled) return
                consume(PowerUp.HAMMER)
                onEvent?.invoke(GameEvent.UsedPowerUp(PowerUp.HAMMER.rawValue, 1))
                flash(listOf(GridPoint(row, col)))
            }
            PowerUp.BOMB -> {
                val spot = GridPoint(row, col)
                val hit = bombBlast(row, col)

                // Two taps: the first aims, the second sets it off. Tapping anywhere else
                // moves the aim there instead, so changing your mind costs nothing. Aiming
                // over empty board is allowed — seeing the footprint is the point of the
                // first tap — but there is nothing to confirm, which the missing tick says.
                if (bombAim == spot && hit.isNotEmpty()) {
                    bombAim = null
                    consume(PowerUp.BOMB)
                    onEvent?.invoke(GameEvent.UsedPowerUp(PowerUp.BOMB.rawValue, hit.size))
                    flash(hit)
                } else {
                    bombAim = spot
                    effects.hapticTap()
                    changed()
                }
            }
            else -> return
        }
    }

    /**
     * The bricks a bomb centred on this square would take, clipped to the board. The view
     * asks too, to decide whether the aim gets a tick to tap.
     */
    fun bombBlast(row: Int, col: Int): List<GridPoint> {
        val hit = ArrayList<GridPoint>()
        for (r in row - 1..row + 1) for (c in col - 1..col + 1) {
            if (r < 0 || r >= SIZE || c < 0 || c >= SIZE) continue
            if (board[r][c].isFilled) hit.add(GridPoint(r, c))
        }
        return hit
    }

    /** Removes cells with a short flash, preserving any gifts underneath. */
    private fun flash(cells: List<GridPoint>) {
        blasting = cells.toSet()
        effects.hapticClear(1)
        changed()

        val gen = generation
        scheduler.after(FLASH_DELAY_MS) {
            if (gen != generation) return@after
            updateBoard { grid ->
                for (p in cells) grid[p.r][p.c] = Cell(colorIndex = null, giftMovesLeft = grid[p.r][p.c].giftMovesLeft)
            }
            blasting = emptySet()
            recheckGameOver()
        }
    }

    /**
     * Turns all three tray pieces 90° at once (Rotate power-up).
     *
     * One charge buys a whole rotating session: tap as many times as you like, each tap
     * turning the whole tray another quarter turn. Starting a drag ends the session.
     */
    fun rotateTray() {
        if (isGameOver || activePower != PowerUp.ROTATE) return

        // The charge is spent on the first turn, not on arming, so arming and changing
        // your mind costs nothing.
        if (!rotateCharged) {
            if (count(PowerUp.ROTATE) <= 0) return
            powerUps[PowerUp.ROTATE] = count(PowerUp.ROTATE) - 1
            effects.powerUp()
            rotateCharged = true
            onEvent?.invoke(GameEvent.UsedPowerUp(PowerUp.ROTATE.rawValue, 0))
        }

        tray = tray.map { it?.copy(shape = it.shape.rotated()) }
        effects.hapticTap()
        // No game-over check mid-session: an awkward quarter turn must be rotatable out of.
        persist()
        changed()
    }

    /**
     * Ends a rotating session — called when the player starts dragging a piece, which is
     * what finishes that use of the prize.
     */
    fun endRotateMode() {
        if (activePower != PowerUp.ROTATE) return
        activePower = null
        rotateCharged = false
        recheckGameOver()
    }

    /** Disarms whatever power-up is armed, refunding an unused rotate session. */
    fun cancelPower() {
        if (activePower == null) return
        val wasRotate = activePower == PowerUp.ROTATE
        bombAim = null
        activePower = null
        rotateCharged = false
        if (wasRotate) recheckGameOver()
    }

    private fun recheckGameOver() {
        val wasOver = isGameOver
        val over = !hasAnyMove
        if (over && !wasOver) effects.gameOver()
        isGameOver = over
        if (isGameOver && !wasOver) {
            onEvent?.invoke(GameEvent.GameOver)
            finishRun()
        }
        persist()
        changed()
    }

    // MARK: - Toast

    /** `power` tints the capsule in a power-up's own colour; null leaves it the usual pink. */
    private fun showToast(message: Toast, power: PowerUp? = null) {
        toastToken += 1
        val token = toastToken
        toastPower = power
        toast = message
        changed()
        scheduler.after(TOAST_MS) {
            if (toastToken == token) {
                toast = null
                changed()
            }
        }
    }

    // MARK: - Seams for the JVM tests (the iOS model's testSet* helpers)

    internal fun testSetTray(pieces: List<TrayPiece?>) { tray = pieces }

    internal fun testSetCell(row: Int, col: Int, colorIndex: Int?, gift: Boolean = false) {
        setCell(row, col, Cell(colorIndex, if (gift) GIFT_LIFESPAN else null))
    }

    internal fun testSetPowerUp(power: PowerUp, count: Int) { powerUps[power] = count }
    internal fun testSetScore(value: Int) { score = value }
    internal fun testSetCombo(value: Int) { combo = value }
    internal fun testCell(row: Int, col: Int): Cell = board[row][col]
    internal fun testDeal(): List<TrayPiece?> = dealTray()

    /** Lays out a representative board, for screenshots (the iOS `-demo` flag). */
    fun seedDemoBoard() {
        val sprinkle = listOf(
            Triple(2, 1, 0), Triple(2, 2, 0), Triple(3, 2, 5), Triple(3, 3, 5), Triple(4, 0, 6), Triple(4, 1, 6),
            Triple(4, 2, 6), Triple(5, 6, 3), Triple(5, 7, 3), Triple(6, 6, 3), Triple(6, 7, 3), Triple(7, 2, 4),
            Triple(7, 3, 4), Triple(8, 8, 7), Triple(9, 0, 1), Triple(9, 1, 1), Triple(9, 2, 1), Triple(9, 3, 1),
            Triple(9, 4, 1), Triple(9, 5, 2), Triple(9, 6, 2), Triple(9, 7, 2), Triple(9, 8, 2),
        )
        board = emptyBoard()
        updateBoard { grid -> for ((r, c, color) in sprinkle) grid[r][c] = Cell(colorIndex = color) }
        run = null   // a staged board never goes on the worldwide board
        setCell(9, 3, board[9][3].copy(giftMovesLeft = 7))   // gift already covered, waiting on its line
        setCell(1, 7, board[1][7].copy(giftMovesLeft = 3))   // gift still sitting on an open square
        score = 1240
        combo = 0
        comboFlared = false
        milestoneScore = null
        milestoneTheme = null
        activePower = null
        bombAim = null
        powerUps[PowerUp.HAMMER] = 3
        powerUps[PowerUp.BOMB] = 5
        powerUps[PowerUp.SHUFFLE] = 1
        powerUps[PowerUp.ROTATE] = 0
        powerUps[PowerUp.UNDO] = 2
        isGameOver = false
        changed()
    }

    /** Debug: shows the game-over card over the demo board (the iOS `-gameOver` flag). */
    fun seedGameOver() {
        seedDemoBoard()
        isGameOver = true
        changed()
    }

    /** Debug: seeds a combo streak (the iOS `-combo` flag). */
    fun seedCombo(n: Int) {
        combo = n
        if (n % COMBO_RAINBOW == 0) {
            comboFlared = true
            repaintSurvivors(rainbow = true)
        }
        changed()
    }

    /** Debug: shows celebration background `n` at full strength (the iOS `-celebrate` flag). */
    fun seedCelebration(n: Int) {
        milestoneScore = score
        milestoneTheme = n
        changed()
    }

    /** Debug: holds up a toast (the iOS `-stickytoast` flag). */
    fun seedToast(message: Toast, power: PowerUp? = null) {
        toastToken += 1
        toastPower = power
        toast = message
        changed()
    }
}
