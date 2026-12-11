package ca.wilsonlam.bricks.game

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before

/** A virtual clock: `pump` runs whatever the model scheduled, in order, without waiting. */
class FakeClock : Scheduler {
    private class Task(val at: Long, val seq: Long, val action: () -> Unit)

    var now = 0L
        private set
    private var seq = 0L
    private val tasks = ArrayList<Task>()

    override fun after(delayMillis: Long, action: () -> Unit) {
        tasks.add(Task(now + delayMillis, seq++, action))
    }

    fun pump(seconds: Double) {
        val end = now + (seconds * 1000).toLong()
        while (true) {
            val next = tasks.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
            tasks.remove(next)
            now = next.at
            next.action()
        }
        now = end
    }
}

/**
 * The shape of tests/main.swift: many labelled checks per scenario. Every failing label is
 * collected and reported together, so one wrong rule doesn't hide the next.
 */
abstract class Checks {
    private val failures = ArrayList<String>()

    protected val store = MemoryStore()
    protected val clock = FakeClock()

    /** Each GameModel built on the same store stands in for relaunching the app. */
    protected fun model() = GameModel(store, clock)

    protected fun fresh(): GameModel {
        val m = model()
        m.newGame()   // also discards any run persisted by an earlier check
        for (power in PowerUp.entries) m.testSetPowerUp(power, 0)  // they now carry over
        m.testSetTray(listOf(null, null, null))
        return m
    }

    /** Lets the model's deferred clear/flash work complete. */
    protected fun pump(seconds: Double = 0.6) = clock.pump(seconds)

    protected fun check(condition: Boolean, label: String) {
        count++
        if (!condition) failures.add(label)
    }

    protected fun bar(length: Int, vertical: Boolean = false) = Shape.bar(length, vertical)

    protected fun piece(shape: Shape) = TrayPiece(shape = shape)

    protected fun tray(vararg pieces: TrayPiece?) = pieces.toList()

    protected fun totalPowerUps(m: GameModel) = PowerUp.entries.sumOf { m.count(it) }

    protected fun giftCount(m: GameModel): Int {
        var n = 0
        for (r in 0 until 10) for (c in 0 until 10) if (m.testCell(r, c).hasGift) n++
        return n
    }

    /** Fills every square except the ones listed. */
    protected fun fillBoardExcept(m: GameModel, free: List<Pair<Int, Int>>) {
        val open = free.map { GridPoint(it.first, it.second) }.toSet()
        for (r in 0 until 10) for (c in 0 until 10) {
            m.testSetCell(r, c, if (open.contains(GridPoint(r, c))) null else 2)
        }
    }

    protected fun placeOne(m: GameModel, row: Int, col: Int) {
        m.testSetTray(tray(piece(bar(1)), null, null))
        m.place(0, row, col)
        pump(0.3)
    }

    /** One turn that clears a line: fills the row up to the last square, then plays a 1x1 into it. */
    protected fun clearLine(m: GameModel, row: Int) {
        for (c in 0 until 9) m.testSetCell(row, c, 2)
        m.testSetTray(tray(piece(bar(1)), null, null))
        m.place(0, row, 9)
        pump(0.35)
    }

    /**
     * Every test asserts the year-round palette unless it says otherwise, so the festive
     * theme starts off here — it ships *on*, and it paints every repaint red and green.
     * `ChristmasTest` turns it back on for its own checks. Mirrors the `Theme.festive =
     * false` that tests/main.swift puts above its repaint section.
     */
    @Before
    fun yearRound() {
        Palette.festive = false
    }

    @After
    fun report() {
        Palette.festive = true
        // How many labelled checks ran, for comparing with tests/main.swift's tally.
        java.io.File("build/check-count.txt").writeText("$count\n")
        assertTrue("FAILED: " + failures.joinToString("; "), failures.isEmpty())
    }

    companion object {
        /** Checks run so far, across every test class in this JVM. */
        @JvmStatic
        var count = 0
    }
}
