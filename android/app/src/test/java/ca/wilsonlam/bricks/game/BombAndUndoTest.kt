package ca.wilsonlam.bricks.game

import org.junit.Test

/** The bomb's aim-then-confirm, and undo handing back the very pieces that were dealt. */
class BombAndUndoTest : Checks() {

    @Test
    fun bombConfirmation() {
        val b1 = fresh()
        for (r in 4..6) for (c in 4..6) b1.testSetCell(r, c, 2)
        b1.testSetPowerUp(PowerUp.BOMB, 1)
        b1.tapPowerUp(PowerUp.BOMB)
        check(b1.powerHint == PowerUp.BOMB.targetHint, "an armed bomb asks you to pick a square")

        b1.applyTargetedPower(5, 5)
        pump(0.4)
        check(b1.bombAim == GridPoint(5, 5), "the first tap aims the bomb")
        check(b1.testCell(5, 5).isFilled, "the first tap blasts nothing")
        check(b1.count(PowerUp.BOMB) == 1, "the first tap spends nothing")
        check(b1.activePower == PowerUp.BOMB, "the bomb stays armed while it is aimed")
        check(b1.powerHint == Hint.BOMB_CONFIRM, "an aimed bomb asks to be confirmed")

        b1.applyTargetedPower(5, 8)
        pump(0.3)
        check(b1.bombAim == GridPoint(5, 8), "a tap elsewhere moves the aim")
        check(b1.count(PowerUp.BOMB) == 1, "moving the aim spends nothing")
        check(b1.testCell(5, 5).isFilled, "moving the aim blasts nothing")

        b1.applyTargetedPower(5, 5)      // re-aims
        b1.applyTargetedPower(5, 5)      // confirms
        pump(0.5)
        check(b1.count(PowerUp.BOMB) == 0, "a second tap on the aimed square spends the bomb")
        check(!b1.testCell(5, 5).isFilled, "the second tap is what blasts")
        check(b1.bombAim == null, "the aim clears once it has gone off")
        check(b1.activePower == null, "the bomb disarms once it has gone off")

        // Aiming over bare board shows the footprint but has nothing to confirm.
        val b2 = fresh()
        b2.testSetPowerUp(PowerUp.BOMB, 1)
        b2.tapPowerUp(PowerUp.BOMB)
        b2.applyTargetedPower(1, 1)
        b2.applyTargetedPower(1, 1)
        pump(0.4)
        check(b2.bombAim == GridPoint(1, 1), "an aim over empty board still shows")
        check(b2.bombBlast(1, 1).isEmpty(), "...with nothing in range")
        check(b2.count(PowerUp.BOMB) == 1, "an aim with nothing under it cannot be confirmed")

        // Changing your mind costs nothing.
        val b3 = fresh()
        b3.testSetCell(2, 2, 1)
        b3.testSetPowerUp(PowerUp.BOMB, 1)
        b3.tapPowerUp(PowerUp.BOMB)
        b3.applyTargetedPower(2, 2)
        b3.cancelPower()
        check(b3.bombAim == null && b3.activePower == null, "cancelling drops the aim")
        check(b3.count(PowerUp.BOMB) == 1, "cancelling an aimed bomb costs nothing")
        check(b3.testCell(2, 2).isFilled, "cancelling an aimed bomb blasts nothing")

        val b4 = fresh()
        for (r in 0 until 10) for (c in 0 until 10) b4.testSetCell(r, c, 0)
        check(b4.bombBlast(5, 5).size == 9, "a blast in the middle takes 9 bricks")
        check(b4.bombBlast(0, 0).size == 4, "a blast in the corner is clipped to 4 (got ${b4.bombBlast(0, 0).size})")
        check(b4.bombBlast(0, 5).size == 6, "and on an edge to 6")
    }

    @Test
    fun placingDropsTheAim() {
        val b = fresh()
        b.testSetCell(5, 5, 1)
        b.testSetPowerUp(PowerUp.BOMB, 1)
        b.tapPowerUp(PowerUp.BOMB)
        b.applyTargetedPower(5, 5)
        b.testSetTray(tray(piece(bar(1)), null, null))
        b.place(0, 0, 0)
        check(b.bombAim == null, "playing a piece drops a half-aimed bomb")
        check(b.count(PowerUp.BOMB) == 1, "without spending it")
    }

    @Test
    fun undoGivesBackTheDeal() {
        val u1 = fresh()
        val held = piece(bar(2))
        u1.testSetTray(tray(held, null, null))
        u1.testSetPowerUp(PowerUp.UNDO, 1)
        u1.place(0, 0, 0)
        pump(0.4)
        val dealt = u1.tray.filterNotNull().map { it.id }
        check(dealt.size == 3, "placing the last piece deals three more")

        u1.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(u1.tray.filterNotNull().map { it.id } == listOf(held.id), "undo gives back the very piece that was played")
        check(!u1.testCell(0, 0).isFilled, "undo takes the piece off the board")

        u1.place(0, 4, 4)
        pump(0.4)
        check(u1.tray.filterNotNull().map { it.id } == dealt, "the deal an undo took back comes round again")

        // Shuffling is a request for new pieces, so it throws the held deal away.
        val u2 = fresh()
        u2.testSetTray(tray(piece(bar(2)), null, null))
        u2.testSetPowerUp(PowerUp.UNDO, 1)
        u2.testSetPowerUp(PowerUp.SHUFFLE, 1)
        u2.place(0, 0, 0)
        pump(0.4)
        val dropped = u2.tray.filterNotNull().map { it.id }
        u2.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        u2.tapPowerUp(PowerUp.SHUFFLE)
        pump(0.3)
        check(u2.tray.filterNotNull().map { it.id } != dropped, "shuffling drops the deal an undo was holding")

        // However the board has changed in the meantime, the tray that comes out is playable.
        val u3 = fresh()
        u3.testSetTray(tray(piece(bar(1)), null, null))
        u3.testSetPowerUp(PowerUp.UNDO, 1)
        u3.place(0, 9, 9)
        pump(0.4)
        u3.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        // Leave three holes in a corner, so only the smallest pieces can go anywhere.
        for (r in 0 until 10) for (c in 0 until 10) u3.testSetCell(r, c, 0)
        for ((r, c) in listOf(0 to 0, 0 to 1, 1 to 0)) u3.testSetCell(r, c, null)
        u3.place(0, 0, 0)
        pump(0.4)
        check(u3.tray.filterNotNull().any { u3.canPlaceAnywhere(it.shape) },
            "a held deal that no longer fits is dropped rather than handed over dead")
    }

    @Test
    fun undoWaitsForTheClear() {
        // Undo while a clear is still playing out would land under the animation finishing.
        val u4 = fresh()
        u4.testSetTray(tray(piece(bar(1)), null, null))
        for (c in 0 until 9) u4.testSetCell(0, c, 1)
        u4.testSetPowerUp(PowerUp.UNDO, 1)
        u4.place(0, 0, 9)
        u4.tapPowerUp(PowerUp.UNDO)
        check(u4.count(PowerUp.UNDO) == 1, "undo mid-clear is ignored rather than fighting the animation")
        pump(0.6)
        check(!u4.testCell(0, 0).isFilled, "the clear still finishes")
        u4.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(u4.count(PowerUp.UNDO) == 0, "undo works once the clear has finished")
        check(u4.testCell(0, 0).isFilled, "...and puts the cleared line back")
        check(u4.score == 0, "...and the score from before it")
    }

    @Test
    fun undoRestoresGifts() {
        val u = fresh()
        u.testSetCell(0, 3, null, gift = true)
        u.testSetTray(tray(piece(bar(5)), piece(bar(5)), null))
        u.testSetPowerUp(PowerUp.UNDO, 1)
        u.place(0, 0, 0)
        pump(0.3)
        check(u.testCell(0, 3).giftMovesLeft == 9, "the gift ticks down with the move")
        u.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(u.testCell(0, 3).giftMovesLeft == 10 && !u.testCell(0, 3).isFilled,
            "undo puts the gift back as it was, uncovered")
        check(u.tray.filterNotNull().size == 2, "and both pieces back in the tray")
    }

    @Test
    fun undoOnlyOneStep() {
        val u = fresh()
        u.testSetTray(tray(piece(bar(1)), piece(bar(1)), piece(bar(1))))
        u.testSetPowerUp(PowerUp.UNDO, 2)
        u.place(0, 0, 0)
        pump(0.3)
        u.place(1, 5, 5)
        pump(0.3)
        u.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(u.testCell(0, 0).isFilled && !u.testCell(5, 5).isFilled, "undo rewinds only the last move")
        u.tapPowerUp(PowerUp.UNDO)
        check(u.count(PowerUp.UNDO) == 1 && u.toast == Toast.NothingToUndo, "a second undo in a row has nothing to rewind")
    }
}
