package ca.wilsonlam.bricks.game

import org.junit.Test

/**
 * The fraction of a second while a clear or a blast settles: nothing may score the same
 * lines twice, and a board swapped in meanwhile must not be touched by the old one's clear.
 */
class SettlingTest : Checks() {

    /** A board one brick short of a full top row, with two pieces to play. */
    private fun rowReady(): GameModel {
        val m = fresh()
        for (c in 1 until 10) m.testSetCell(0, c, 2)
        m.testSetTray(tray(piece(bar(1)), piece(bar(1)), piece(bar(1))))
        return m
    }

    @Test
    fun noPlacingWhileAClearSettles() {
        val m = rowReady()
        check(m.place(0, 0, 0), "the first piece completes the row")
        check(m.isSettling, "the row is clearing")
        val before = m.score
        check(!m.place(1, 5, 5), "a second piece can't land while the row is still clearing")
        check(m.tray[1] != null && !m.testCell(5, 5).isFilled, "...and stays in the tray")
        pump(0.3)
        check(m.score == before + 10, "the row scores once (${m.score - before} for 10 cells)")
        check(m.combo == 1, "and counts one line toward the streak (${m.combo})")
        check(m.run?.lines == 1, "and one line on the worldwide counters (${m.run?.lines})")
        check(m.place(1, 5, 5), "once it has settled, play carries on")
    }

    @Test
    fun noBlastingWhileAClearSettles() {
        val m = rowReady()
        m.testSetCell(5, 5, 3)
        m.testSetPowerUp(PowerUp.HAMMER, 1)
        m.place(0, 0, 0)
        m.tapPowerUp(PowerUp.HAMMER)
        m.applyTargetedPower(5, 5)
        check(m.count(PowerUp.HAMMER) == 1, "the hammer isn't spent while a clear settles")
        pump(0.3)
        m.applyTargetedPower(5, 5)
        pump(0.3)
        check(m.count(PowerUp.HAMMER) == 0 && !m.testCell(5, 5).isFilled, "and works once it has")
    }

    @Test
    fun adoptedGameIgnoresTheOldClear() {
        // Another device's game, saved later than anything here.
        val other = rowReady()
        other.testSetScore(500)
        other.testSetTray(tray(piece(bar(2)), null, null))
        other.place(0, 7, 7)
        pump()
        val data = other.savedGame!!
        val otherScore = other.score

        val m = rowReady()
        m.place(0, 0, 0)     // a row starts clearing...
        check(m.adopt(data, otherSavedAt = Long.MAX_VALUE, otherBest = 0), "the newer game is taken over")
        pump(0.3)            // ...and its timer fires on the adopted board
        check(m.score == otherScore, "the old clear adds nothing to the adopted game (${m.score} vs $otherScore)")
        check(m.testCell(7, 7).isFilled && m.testCell(7, 8).isFilled, "and empties none of its bricks")
        check(!m.isSettling, "nothing is left settling")
    }

    @Test
    fun newGameIgnoresTheOldClear() {
        val m = rowReady()
        m.place(0, 0, 0)
        m.newGame()
        m.testSetTray(tray(piece(bar(1)), null, null))
        pump(0.3)
        check(m.score == 0 && m.combo == 0, "the abandoned game's clear doesn't score in the new one")
    }

    @Test
    fun unreadableSaveStillCounts() {
        store.putString(GameModel.SAVE_KEY, "{not a game")
        val finished = ArrayList<FinishedGame>()
        val m = GameModel(store, clock, now = { clock.now })
        m.onFinished = { finished.add(it) }
        check(m.run != null, "a save that can't be read starts a fresh game with its counters")
        m.testSetTray(tray(piece(bar(2)), null, null))
        m.place(0, 0, 0)
        pump()
        m.newGame()
        check(finished.size == 1, "so that game is sent like any other (${finished.size})")
    }
}
