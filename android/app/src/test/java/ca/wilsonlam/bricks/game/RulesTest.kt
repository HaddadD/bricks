package ca.wilsonlam.bricks.game

import org.junit.Test

/** Placement and scoring, gifts, power-ups, game over and dealing. */
class RulesTest : Checks() {

    @Test
    fun placementAndScoring() {
        val m1 = fresh()
        m1.testSetTray(tray(piece(bar(5)), null, null))
        check(m1.place(0, 0, 0), "5-bar places at 0,0")
        check(m1.score == 5, "score = cells placed (got ${m1.score})")
        check(!m1.place(0, 0, 0), "cannot place an already-used slot")

        val m2 = fresh()
        m2.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        m2.place(0, 0, 0)
        m2.place(1, 0, 5)
        pump()
        check((0 until 10).all { !m2.testCell(0, it).isFilled }, "completed row clears")
        check(m2.score == 20, "10 placed + 10 cleared cells, no line bonus = 20 (got ${m2.score})")

        val m3 = fresh()
        for (r in 0 until 9) m3.testSetCell(r, 3, 4)
        m3.testSetTray(tray(piece(bar(1)), null, null))
        m3.place(0, 9, 3)
        pump()
        check((0 until 10).all { !m3.testCell(it, 3).isFilled }, "completed column clears")
    }

    @Test
    fun placementLegality() {
        val m = fresh()
        check(!m.canPlace(bar(5), 0, 6), "a piece hanging off the right edge does not fit")
        check(!m.canPlace(bar(5, vertical = true), 6, 0), "nor off the bottom")
        check(!m.canPlace(bar(1), -1, 0), "nor above the top")
        m.testSetCell(4, 4, 1)
        check(!m.canPlace(Shape.filled(2, 2), 3, 3), "nor over a brick")
        check(m.canPlace(Shape.filled(2, 2), 2, 2), "but right next to it is fine")
        m.testSetTray(tray(piece(bar(2)), null, null))
        check(!m.place(0, 4, 3), "an illegal drop is refused")
        check(m.tray[0] != null && m.score == 0, "and leaves the piece in the tray and the score alone")
        check(!m.place(1, 0, 0), "an empty slot places nothing")
        check(!m.place(5, 0, 0), "nor does a slot that doesn't exist")
    }

    @Test
    fun multiLineBonus() {
        // A row and a column together: 19 cells x 1.5.
        val m2b = fresh()
        for (c in 0 until 9) m2b.testSetCell(4, c, 2)                    // row 4 needs one cell
        for (r in 0 until 10) if (r != 4) m2b.testSetCell(r, 9, 2)       // col 9 too
        m2b.testSetScore(0)
        m2b.testSetTray(tray(piece(bar(1)), null, null))
        m2b.place(0, 4, 9)
        pump()
        check(m2b.score == 1 + 29, "a row and column together pay 1 placed + 19 cells x1.5 = 30 (got ${m2b.score})")

        // Two rows at once: 20 cells x 1.5 = 30, plus the piece.
        val m2c = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) m2c.testSetCell(r, c, 2)
        m2c.testSetScore(0)
        m2c.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        m2c.place(0, 3, 9)
        pump()
        check(m2c.score == 2 + 30, "two rows at once pay 2 placed + 20 cells x1.5 = 32 (got ${m2c.score})")

        // Three lines at once gets the same flat 1.5x, not a bigger one.
        val m2d = fresh()
        for (r in listOf(0, 1)) for (c in 0 until 10) m2d.testSetCell(r, c, 2)
        for (r in 3 until 10) m2d.testSetCell(r, 5, 2)
        m2d.testSetScore(0)
        m2d.testSetTray(tray(piece(bar(1)), null, null))
        m2d.place(0, 2, 5)
        pump()
        // rows 0 and 1 (20 cells) plus column 5 (10 cells, 2 already counted) = 28 cells
        check(m2d.score == 1 + 42, "three lines pay 1 placed + 28 cells x1.5 = 43 (got ${m2d.score})")

        // A single line is untouched.
        val m2e = fresh()
        for (c in 0 until 9) m2e.testSetCell(7, c, 2)
        m2e.testSetScore(0)
        m2e.testSetTray(tray(piece(bar(1)), null, null))
        m2e.place(0, 7, 9)
        pump()
        check(m2e.score == 1 + 10, "one line stays at face value: 1 placed + 10 cells (got ${m2e.score})")

        // An odd count rounds half away from zero, as Swift's rounded() does: 19 x 1.5 = 28.5 -> 29.
        check(DragTargeting.roundHalfAway(28.5) == 29.0, "28.5 rounds to 29")
        check(DragTargeting.roundHalfAway(-0.5) == -1.0, "-0.5 rounds to -1, as in Swift")
    }

    @Test
    fun multiLineToast() {
        val m = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) m.testSetCell(r, c, 2)
        m.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        m.place(0, 3, 9)
        pump(0.3)
        check(m.toast == Toast.Points(30), "a multi-line clear says what it paid (got ${m.toast})")
        check(m.toastPower == null, "in the usual pink")
        pump(2.0)
        check(m.toast == null, "and the toast goes away on its own")

        val single = fresh()
        clearLine(single, 0)
        check(single.toast == null, "a single line has no toast")
    }

    @Test
    fun bestScore() {
        val m = fresh()
        m.testSetTray(tray(piece(bar(5)), null, null))
        m.place(0, 0, 0)
        pump(0.3)
        check(m.best >= 5, "the best score follows the score up")
        val before = m.best
        m.newGame()
        check(m.best == before, "a new game keeps the best")
        check(model().best == before, "and the best survives a relaunch")
    }

    @Test
    fun gifts() {
        val m4 = fresh()
        m4.testSetCell(0, 3, null, gift = true)
        m4.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        check(m4.canPlace(bar(5), 0, 0), "a gift square is still free to build on")
        m4.place(0, 0, 0)
        check(m4.testCell(0, 3).isFilled && m4.testCell(0, 3).hasGift, "gift survives under the brick placed on it")
        m4.place(1, 0, 5)
        pump()
        check(totalPowerUps(m4) == 1, "clearing the gift's line earns one power-up")
        check(m4.toast is Toast.PowerUpWon && m4.toastPower != null, "the toast names the power-up, in its colour")

        val m5 = fresh()
        m5.testSetCell(5, 5, null, gift = true)
        m5.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        m5.place(0, 0, 0)
        m5.place(1, 0, 5)
        pump()
        check(totalPowerUps(m5) == 0, "an uncleared gift earns nothing")
        check(m5.testCell(5, 5).hasGift, "the uncleared gift stays on the board")

        val m6 = fresh()
        for (p in PowerUp.entries) m6.testSetPowerUp(p, PowerUp.MAX_PER_TYPE)
        m6.testSetCell(0, 3, null, gift = true)
        m6.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        m6.place(0, 0, 0)
        m6.place(1, 0, 5)
        pump()
        check(PowerUp.entries.all { m6.count(it) == 5 }, "power-ups cap at 5 each")
        check(m6.score == 120, "a gift won at the cap pays 100 bonus instead (got ${m6.score})")
        check(m6.toast == Toast.Bonus, "and says so")

        val m7 = fresh()
        m7.testSetTray(tray(piece(bar(1)), null, null))
        m7.place(0, 9, 9)
        pump(0.3)
        check(giftCount(m7) == 0, "no gift before the first threshold")

        m7.testSetScore(400)                       // past any starting threshold (280-320)
        m7.testSetTray(tray(piece(bar(1)), null, null))
        m7.place(0, 9, 8)
        pump(0.3)
        check(giftCount(m7) == 1, "a gift appears once ~300 points is passed (got ${giftCount(m7)})")
        check(m7.toast == Toast.GiftAppeared, "with a toast")

        m7.testSetScore(500)                       // only ~100 further on: too soon for another
        m7.testSetTray(tray(piece(bar(1)), null, null))
        m7.place(0, 9, 7)
        pump(0.3)
        check(giftCount(m7) == 1, "no second gift after only ~100 more points")

        m7.testSetScore(1000)                      // past the next ~300 step
        m7.testSetTray(tray(piece(bar(1)), null, null))
        m7.place(0, 9, 6)
        pump(0.3)
        check(giftCount(m7) == 2, "a second gift appears ~300 points later (got ${giftCount(m7)})")
    }

    @Test
    fun pendingGift() {
        // A gift earned with nowhere to land waits for the next move.
        // Gifts sit open down the diagonal, so no line is full, and the only other open
        // square is (0, 1). Filling it leaves no unclaimed square for the gift earned.
        val m = fresh()
        fillBoardExcept(m, (0 until 10).map { it to it } + (0 to 1))
        for (i in 0 until 10) m.testSetCell(i, i, null, gift = true)
        m.testSetScore(400)
        m.testSetTray(tray(piece(bar(1)), piece(bar(1)), null))
        m.place(0, 0, 1)
        pump(0.3)
        check(giftCount(m) == 10, "a gift earned with nowhere to land does not appear yet (got ${giftCount(m)})")
        check(!m.isGameOver, "a gift square can still be built on")
        m.place(1, 0, 0)            // completes row 0 and column 0, claiming the gift there
        pump(0.6)
        check(totalPowerUps(m) == 1, "the covered gift pays out")
        check(giftCount(m) == 10, "and the gift that was waiting lands as soon as there is room (got ${giftCount(m)})")
    }

    @Test
    fun giftExpiry() {
        val g1 = fresh()
        g1.testSetCell(0, 0, null, gift = true)
        check(g1.testCell(0, 0).giftMovesLeft == 10, "a new gift starts at 10 moves")

        // Each placement ticks it down one.
        for (expected in listOf(9, 8, 7)) {
            g1.testSetTray(tray(piece(bar(1)), null, null))
            g1.place(0, 9, expected)
            pump(0.3)
            check(g1.testCell(0, 0).giftMovesLeft == expected,
                "after a move the gift reads $expected (got ${g1.testCell(0, 0).giftMovesLeft})")
        }

        // Run the remaining moves out and it should vanish.
        val g2 = fresh()
        g2.testSetCell(0, 0, null, gift = true)
        for (i in 0 until 9) {
            g2.testSetTray(tray(piece(bar(1)), null, null))
            g2.place(0, 9, i)
            pump(0.25)
        }
        check(g2.testCell(0, 0).giftMovesLeft == 1, "the gift survives nine moves, reading 1")
        g2.testSetTray(tray(piece(bar(1)), null, null))
        g2.place(0, 9, 9)
        pump(0.25)
        check(!g2.testCell(0, 0).hasGift, "the gift expires on the tenth move")
        check(totalPowerUps(g2) == 0, "an expired gift pays nothing")

        // Claiming it in time still works.
        val g3 = fresh()
        g3.testSetCell(0, 3, null, gift = true)
        g3.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        g3.place(0, 0, 0)
        g3.place(1, 0, 5)
        pump()
        check(totalPowerUps(g3) == 1, "a gift claimed in time still pays out")
    }

    @Test
    fun powerUps() {
        val m8 = fresh()
        m8.testSetCell(5, 5, 3)
        m8.testSetPowerUp(PowerUp.HAMMER, 1)
        m8.activePower = PowerUp.HAMMER
        m8.applyTargetedPower(5, 5)
        pump(0.4)
        check(!m8.testCell(5, 5).isFilled, "hammer smashes one brick")
        check(m8.count(PowerUp.HAMMER) == 0, "hammer is consumed")

        val m8b = fresh()
        m8b.testSetPowerUp(PowerUp.HAMMER, 1)
        m8b.tapPowerUp(PowerUp.HAMMER)
        m8b.applyTargetedPower(5, 5)
        check(m8b.count(PowerUp.HAMMER) == 1 && m8b.activePower == PowerUp.HAMMER,
            "a hammer on an empty square does nothing and stays armed")

        val m9 = fresh()
        for (r in 4..6) for (c in 4..6) m9.testSetCell(r, c, 2)
        m9.testSetCell(4, 5, null, gift = true)
        m9.testSetPowerUp(PowerUp.BOMB, 2)
        m9.activePower = PowerUp.BOMB
        m9.applyTargetedPower(5, 5)      // aims
        m9.applyTargetedPower(5, 5)      // confirms
        pump(0.4)
        var remaining = 0
        for (r in 0 until 10) for (c in 0 until 10) if (m9.testCell(r, c).isFilled) remaining++
        check(remaining == 0, "bomb clears a 3x3 area (got $remaining left)")
        check(m9.count(PowerUp.BOMB) == 1, "bomb is consumed once")
        check(m9.testCell(4, 5).hasGift, "a gift under blasted bricks is not destroyed")

        val m10 = fresh()
        m10.testSetTray(tray(piece(bar(5)), null, null))
        m10.place(0, 3, 0)
        pump(0.3)
        m10.testSetPowerUp(PowerUp.UNDO, 1)
        m10.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(m10.score == 0 && !m10.testCell(3, 0).isFilled, "undo rewinds the last move")
        check(m10.count(PowerUp.UNDO) == 0, "undo is consumed")
        check(m10.toast == Toast.MoveUndone && m10.toastPower == PowerUp.UNDO, "undo says so, in its own colour")

        val m10b = fresh()
        m10b.testSetPowerUp(PowerUp.UNDO, 1)
        m10b.tapPowerUp(PowerUp.UNDO)
        check(m10b.count(PowerUp.UNDO) == 1 && m10b.toast == Toast.NothingToUndo,
            "undo with nothing to rewind spends nothing and says so")
    }

    @Test
    fun rotate() {
        val m11 = fresh()
        m11.testSetTray(tray(piece(bar(5)), piece(bar(3)), piece(bar(2))))
        m11.testSetPowerUp(PowerUp.ROTATE, 2)
        m11.tapPowerUp(PowerUp.ROTATE)
        check(m11.activePower == PowerUp.ROTATE, "tapping rotate arms a rotating session")
        check(m11.count(PowerUp.ROTATE) == 2, "arming alone does not spend the charge")
        check(m11.powerHint == Hint.ROTATE_TARGET, "an armed rotate explains itself")

        m11.rotateTray()
        check(
            m11.tray[0]?.shape == bar(5, vertical = true) && m11.tray[1]?.shape == bar(3, vertical = true) &&
                m11.tray[2]?.shape == bar(2, vertical = true),
            "one tap turns all three pieces together",
        )
        check(m11.count(PowerUp.ROTATE) == 1, "the first turn spends one charge")

        m11.rotateTray()
        m11.rotateTray()
        check(m11.tray[0]?.shape == bar(5, vertical = true), "three taps leave the tray a quarter turn on")
        check(m11.count(PowerUp.ROTATE) == 1, "extra taps in the same session are free")
        check(m11.activePower == PowerUp.ROTATE, "the session stays armed while tapping")

        m11.endRotateMode()
        check(m11.activePower == null, "starting a drag ends the session")
        m11.rotateTray()
        check(m11.tray[0]?.shape == bar(5, vertical = true), "rotating does nothing once the session ended")
        check(m11.count(PowerUp.ROTATE) == 1, "and costs nothing")

        // Arming then changing your mind is free.
        val m11b = fresh()
        m11b.testSetPowerUp(PowerUp.ROTATE, 1)
        m11b.tapPowerUp(PowerUp.ROTATE)
        m11b.tapPowerUp(PowerUp.ROTATE)
        check(m11b.activePower == null && m11b.count(PowerUp.ROTATE) == 1,
            "arming and disarming without turning costs nothing")

        // A fresh session needs a charge of its own.
        val m11c = fresh()
        m11c.testSetTray(tray(piece(bar(3)), null, null))
        m11c.testSetPowerUp(PowerUp.ROTATE, 1)
        m11c.tapPowerUp(PowerUp.ROTATE)
        m11c.rotateTray()
        m11c.endRotateMode()
        check(m11c.count(PowerUp.ROTATE) == 0, "the session spent the last charge")
        m11c.tapPowerUp(PowerUp.ROTATE)
        check(m11c.activePower == null, "with none left, rotate cannot be armed again")

        // Rotating keeps each piece's identity and colour.
        val m11d = fresh()
        val held = piece(bar(4))
        m11d.testSetTray(tray(held, null, null))
        m11d.testSetPowerUp(PowerUp.ROTATE, 1)
        m11d.tapPowerUp(PowerUp.ROTATE)
        m11d.rotateTray()
        check(m11d.tray[0]?.id == held.id && m11d.tray[0]?.colorIndex == held.colorIndex,
            "a turned piece is the same piece, in the same colour")
    }

    @Test
    fun shuffleAndArming() {
        val m12 = fresh()
        val before = m12.tray.mapNotNull { it?.id }
        m12.testSetPowerUp(PowerUp.SHUFFLE, 1)
        m12.tapPowerUp(PowerUp.SHUFFLE)
        check(m12.tray.mapNotNull { it?.id } != before && m12.tray.filterNotNull().size == 3,
            "shuffle deals three new pieces")
        check(m12.count(PowerUp.SHUFFLE) == 0, "shuffle is consumed")
        check(m12.toast == Toast.Shuffled && m12.toastPower == PowerUp.SHUFFLE, "shuffle says so, in its own colour")

        val m13 = fresh()
        m13.testSetPowerUp(PowerUp.HAMMER, 3)
        m13.tapPowerUp(PowerUp.HAMMER)
        check(m13.activePower == PowerUp.HAMMER, "tapping hammer arms it")
        check(m13.powerHint == Hint.HAMMER_TARGET, "an armed hammer explains itself")
        m13.tapPowerUp(PowerUp.HAMMER)
        check(m13.activePower == null, "tapping again disarms it")
        m13.testSetPowerUp(PowerUp.BOMB, 0)
        m13.tapPowerUp(PowerUp.BOMB)
        check(m13.activePower == null, "an empty power-up cannot be armed")
        check(m13.powerHint == null, "nothing armed, no hint")

        // Arming one power-up while another is armed switches to it.
        m13.testSetPowerUp(PowerUp.BOMB, 1)
        m13.tapPowerUp(PowerUp.HAMMER)
        m13.tapPowerUp(PowerUp.BOMB)
        check(m13.activePower == PowerUp.BOMB, "arming the bomb over the hammer switches to the bomb")
    }

    @Test
    fun gameOver() {
        val m14 = fresh()
        for (r in 0 until 10) for (c in 0 until 10) m14.testSetCell(r, c, 0)
        m14.testSetPowerUp(PowerUp.SHUFFLE, 1)
        m14.tapPowerUp(PowerUp.SHUFFLE)
        pump(0.3)
        check(m14.isGameOver, "full board with no fit ends the game")

        // A lost game is lost: power-ups cannot be spent to dig out of it.
        m14.testSetPowerUp(PowerUp.BOMB, 1)
        m14.tapPowerUp(PowerUp.BOMB)
        check(m14.activePower == null, "a power-up cannot be armed once the game is over")
        m14.activePower = PowerUp.BOMB                 // even if something forced it through
        m14.applyTargetedPower(5, 5)
        pump(0.5)
        check(m14.isGameOver, "the board stays lost")
        check(m14.count(PowerUp.BOMB) == 1, "the unusable power-up is not consumed")

        // ...but it carries into the next game.
        m14.newGame()
        check(!m14.isGameOver && m14.score == 0, "New game starts clean")
        check(m14.count(PowerUp.BOMB) == 1, "power-ups carry over into the next game")
        check(m14.canPlaceAnywhere(bar(1)), "the new board is empty")
        check(m14.tray.filterNotNull().size == 3, "and the tray is dealt afresh")
    }

    @Test
    fun gameOverSound() {
        var losses = 0
        val m = fresh()
        m.effects = object : GameEffects { override fun gameOver() { losses++ } }
        fillBoardExcept(m, listOf(0 to 0))
        m.testSetTray(tray(piece(bar(2)), piece(bar(3)), null))
        m.testSetPowerUp(PowerUp.ROTATE, 1)
        m.tapPowerUp(PowerUp.ROTATE)
        m.cancelPower()
        check(m.isGameOver && losses == 1, "running out plays the losing sound once")
        m.testSetPowerUp(PowerUp.SHUFFLE, 0)
        m.cancelPower()
        check(losses == 1, "and not again for the same loss")
    }

    @Test
    fun dealing() {
        // A board with a single open square: only a 1x1 fits anywhere.
        val d1 = fresh()
        fillBoardExcept(d1, listOf(4 to 4))
        check(d1.canPlaceAnywhere(bar(1)), "a 1x1 fits the single open square")
        check(!d1.canPlaceAnywhere(bar(2)), "nothing larger does")

        var worstCase = 0
        var short = 0
        repeat(400) {
            val deal = d1.testDeal().filterNotNull()
            if (deal.size != 3) short++
            if (deal.none { d1.canPlaceAnywhere(it.shape) }) worstCase++
        }
        check(short == 0, "a deal is always three pieces")
        check(worstCase == 0, "400 deals on a one-square board always include a playable piece ($worstCase bad)")

        // Two awkward open squares that are not adjacent — still only 1x1s fit.
        val d2 = fresh()
        fillBoardExcept(d2, listOf(0 to 0, 9 to 9))
        var bad2 = 0
        repeat(400) { if (d2.testDeal().filterNotNull().none { d2.canPlaceAnywhere(it.shape) }) bad2++ }
        check(bad2 == 0, "same on a two-square board ($bad2 bad)")

        // On an open board the deal is left alone — no forcing.
        val d3 = fresh()
        var allThreeFit = 0
        repeat(200) {
            if (d3.testDeal().filterNotNull().all { d3.canPlaceAnywhere(it.shape) }) allThreeFit++
        }
        check(allThreeFit == 200, "every piece fits on an empty board")

        // Shuffle gets the same guarantee.
        val d4 = fresh()
        fillBoardExcept(d4, listOf(4 to 4))
        d4.testSetPowerUp(PowerUp.SHUFFLE, 5)
        var badShuffle = 0
        repeat(40) {
            d4.tapPowerUp(PowerUp.SHUFFLE)
            d4.testSetPowerUp(PowerUp.SHUFFLE, 5)
            if (d4.tray.filterNotNull().none { d4.canPlaceAnywhere(it.shape) }) badShuffle++
        }
        check(badShuffle == 0, "shuffling never deals three dead pieces ($badShuffle bad)")

        // Losing is still possible — just not from the deal.
        val d5 = fresh()
        fillBoardExcept(d5, listOf(0 to 0, 0 to 1))
        d5.testSetTray(tray(piece(bar(2)), null, null))
        d5.place(0, 0, 0)
        pump()
        check(d5.isGameOver || d5.tray.filterNotNull().size == 3,
            "filling the last gap either ends the game or deals a fresh playable tray")
    }

    @Test
    fun trayRefillsOnlyWhenEmpty() {
        val m = fresh()
        m.testSetTray(tray(piece(bar(1)), piece(bar(1)), null))
        m.place(0, 0, 0)
        pump(0.3)
        check(m.tray.filterNotNull().size == 1, "the tray does not refill while a piece is left")
        m.place(1, 5, 5)
        pump(0.3)
        check(m.tray.filterNotNull().size == 3, "it refills once the last piece is played")
    }
}
