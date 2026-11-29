package ca.wilsonlam.bricks.game

import org.junit.Test
import kotlin.math.abs

/** Milestones, the multi-line repaint and the combo streak. */
class CelebrationTest : Checks() {

    @Test
    fun milestones() {
        val k1 = fresh()
        check(k1.celebrationLevel == 0.0, "no celebration at the start")
        k1.testSetScore(998)
        placeOne(k1, 0, 0)                 // 999 — still short
        check(k1.milestoneScore == null, "nothing fires below 1000")

        k1.testSetScore(998)
        k1.testSetTray(tray(piece(bar(5)), null, null))
        k1.place(0, 2, 0)                  // 1003
        pump(0.3)
        check(k1.milestoneScore == 1003, "crossing 1000 records the score it fired at (got ${k1.milestoneScore})")
        check(k1.celebrationLevel == 1.0, "the celebration starts at full strength")
        check(k1.milestoneTheme != null && k1.milestoneTheme!! in 0 until Palette.celebrationCount,
            "a celebration background is drawn")
        check(Palette.celebrationCount == 7, "there are seven celebration backgrounds")
        check(k1.toast == Toast.Milestone(1000), "the toast names the thousand passed")

        // It fades linearly over the next 200 points.
        k1.testSetScore(1053)
        check(abs(k1.celebrationLevel - 0.75) < 0.001, "a quarter of the way back (got ${k1.celebrationLevel})")
        k1.testSetScore(1103)
        check(abs(k1.celebrationLevel - 0.5) < 0.001, "halfway back at +100 (got ${k1.celebrationLevel})")
        k1.testSetScore(1203)
        check(k1.celebrationLevel == 0.0, "fully back to normal at +200")
        k1.testSetScore(1500)
        check(k1.celebrationLevel == 0.0, "and stays there")

        // No re-fire until the next whole thousand.
        k1.testSetScore(1500)
        placeOne(k1, 3, 0)
        check(k1.milestoneScore == 1003, "it does not fire again mid-thousand")

        k1.testSetScore(1999)
        placeOne(k1, 4, 0)                 // 2000
        check(k1.milestoneScore == 2000, "the next thousand fires again (got ${k1.milestoneScore})")
        check(k1.celebrationLevel == 1.0, "and starts at full strength again")
    }

    @Test
    fun backgroundsNeverRepeat() {
        // Across many milestones the background never repeats back to back, and over time
        // every one of the seven gets used.
        val seen = HashSet<Int>()
        var previous: Int? = null
        var missed = 0
        var repeated = 0
        val k4 = fresh()
        for (step in 1..60) {
            for (r in 0 until 10) for (c in 0 until 10) k4.testSetCell(r, c, null)
            k4.testSetScore(step * GameModel.MILESTONE_STEP - 2)
            k4.testSetTray(tray(piece(bar(5)), null, null))
            val before = k4.milestoneScore
            k4.place(0, 0, 0)
            pump(0.12)
            val now = k4.milestoneTheme
            if (k4.milestoneScore == before || now == null) { missed++; continue }
            if (now == previous) repeated++
            seen.add(now)
            previous = now
        }
        check(missed == 0, "every milestone fired ($missed missed)")
        check(repeated == 0, "no milestone repeated the previous background ($repeated repeats)")
        check(seen.size == 7, "all seven backgrounds come up over 60 milestones (saw ${seen.size})")
    }

    @Test
    fun milestoneEdges() {
        // Landing exactly on the milestone counts.
        val k2 = fresh()
        k2.testSetScore(995)
        k2.testSetTray(tray(piece(bar(5)), null, null))
        k2.place(0, 0, 0)      // exactly 1000
        pump(0.3)
        check(k2.milestoneScore == 1000, "landing exactly on 1000 fires (got ${k2.milestoneScore})")

        val k3 = fresh()
        k3.testSetScore(2500)
        placeOne(k3, 0, 0)
        check(k3.milestoneScore == 2501, "a run starting past several thousands fires once at the current score")

        // New game clears it.
        k3.newGame()
        check(k3.milestoneScore == null && k3.celebrationLevel == 0.0, "New game clears the celebration")
    }

    @Test
    fun milestoneSoundAndEvents() {
        var fanfares = 0
        val k = fresh()
        k.effects = object : GameEffects { override fun milestone() { fanfares++ } }
        val heard = ArrayList<GameEvent>()
        k.onEvent = { heard.add(it) }
        k.testSetScore(999)
        placeOne(k, 0, 0)
        check(fanfares == 1, "a milestone plays its fanfare")
        check(heard.any { it is GameEvent.Celebration }, "and reports the celebration")
    }

    @Test
    fun repaint() {
        check((0 until 9).map { Palette.rainbowIndex(0, it) }.toSet().size == 9, "the rainbow runs through all nine pastels")
        check(Palette.rainbowIndex(3, 4) == Palette.rainbowIndex(4, 3), "it bands on row + col, so it reads as diagonal stripes")
        check((0 until 200).all { Palette.randomBlock(avoiding = 3) != 3 }, "a repaint never redraws the colour it is avoiding")

        // Two rows at once: everything left standing ends up one colour.
        val r1 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) r1.testSetCell(r, c, 2)
        r1.testSetCell(7, 7, 2)
        r1.testSetCell(8, 1, 5)
        r1.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        r1.place(0, 3, 9)
        pump()
        val left1 = r1.testCell(7, 7).colorIndex
        val left2 = r1.testCell(8, 1).colorIndex
        check(left1 != null && left1 == left2, "two lines repaint every survivor the same colour (got $left1 / $left2)")

        // One line leaves the board alone.
        val r2 = fresh()
        for (c in 0 until 9) r2.testSetCell(7, c, 2)
        r2.testSetCell(0, 0, 5)
        r2.testSetTray(tray(piece(bar(1)), null, null))
        r2.place(0, 7, 9)
        pump()
        check(r2.testCell(0, 0).colorIndex == 5, "a single line does not repaint anything")

        // Five lines at once: diagonal rainbow instead of one colour.
        val r3 = fresh()
        for (r in 0 until 5) for (c in 0 until 9) r3.testSetCell(r, c, 2)
        val survivors = listOf(7 to 0, 7 to 1, 8 to 0, 9 to 4)
        for ((r, c) in survivors) r3.testSetCell(r, c, 2)
        r3.testSetTray(tray(piece(bar(5, vertical = true)), null, null))
        r3.place(0, 0, 9)
        pump()
        check(survivors.all { (r, c) -> r3.testCell(r, c).colorIndex == Palette.rainbowIndex(r, c) },
            "five lines lay a rainbow over the survivors")
        check(r3.testCell(7, 0).colorIndex != r3.testCell(7, 1).colorIndex, "neighbouring survivors sit in different rainbow bands")

        // A board already wearing one colour always changes to a different one.
        var sameAgain = 0
        var lost = 0
        repeat(6) {
            val r4 = fresh()
            for (r in listOf(3, 4)) for (c in 0 until 9) r4.testSetCell(r, c, 6)
            r4.testSetCell(7, 7, 6)
            r4.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
            r4.place(0, 3, 9)
            pump(0.35)
            if (r4.testCell(7, 7).colorIndex == 6) sameAgain++
            if (r4.testCell(7, 7).colorIndex == null) lost++
        }
        check(lost == 0, "every round kept its survivor")
        check(sameAgain == 0, "repainting a one-colour board always picks another colour ($sameAgain repeats)")

        // The tray is not touched: a piece still wears its family colour after a repaint.
        val r5 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) r5.testSetCell(r, c, 2)
        r5.testSetCell(7, 7, 2)
        r5.testSetTray(tray(piece(bar(2, vertical = true)), piece(bar(4)), null))
        r5.place(0, 3, 9)
        pump()
        check(r5.tray[1]?.colorIndex == piece(bar(4)).colorIndex, "tray pieces keep their family colour through a repaint")

        // Gifts ride through a repaint.
        val r6 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) r6.testSetCell(r, c, 2)
        r6.testSetCell(7, 7, 2, gift = true)
        r6.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        r6.place(0, 3, 9)
        pump()
        check(r6.testCell(7, 7).hasGift, "a gift under a repainted brick stays")
    }

    @Test
    fun comboStreak() {
        val x1 = fresh()
        check(x1.combo == 0, "no streak at the start")
        clearLine(x1, 0)
        check(x1.combo == 1, "the first clear is not a combo yet")
        clearLine(x1, 1)
        check(x1.combo == 2, "a clear on the very next turn starts the streak at 2")
        clearLine(x1, 2)
        check(x1.combo == 3, "and keeps counting")

        placeOne(x1, 5, 5)        // a turn that completes nothing
        check(x1.combo == 0, "a turn that clears nothing breaks the streak")
        clearLine(x1, 3)
        check(x1.combo == 1, "and the next clear starts over at 1")
    }

    @Test
    fun comboRainbow() {
        val marks = listOf(7 to 0, 7 to 1, 8 to 0)
        // Survivors go rainbow on the fifth combo, even though each clear is a single line.
        val x2 = fresh()
        for ((r, c) in marks) x2.testSetCell(r, c, 2)
        for (row in 0 until 3) clearLine(x2, row)
        check(x2.combo == 3, "three clears in a row")
        check(marks.all { (r, c) -> x2.testCell(r, c).colorIndex == 2 }, "single-line clears below the fifth leave the colours alone")

        for (row in 3 until 5) clearLine(x2, row)
        check(x2.combo == 5, "five clears in a row")
        check(x2.comboFlared, "the badge flares on the fifth")
        check(marks.all { (r, c) -> x2.testCell(r, c).colorIndex == Palette.rainbowIndex(r, c) },
            "the fifth combo turns the whole board rainbow")

        // Repaint them flat again so the next rainbow is something we can actually see.
        for ((r, c) in marks) x2.testSetCell(r, c, 2)
        for (row in 0 until 4) clearLine(x2, row)
        check(x2.combo == 9, "the streak keeps running past five")
        check(!x2.comboFlared, "and stops flaring after the rainbow step")
        check(x2.testCell(7, 0).colorIndex == 2, "combos in between leave the board alone")
        clearLine(x2, 4)
        check(x2.combo == 10, "reaching ten")
        check(marks.all { (r, c) -> x2.testCell(r, c).colorIndex == Palette.rainbowIndex(r, c) },
            "and every multiple of five goes rainbow again")

        // Lines broken together each count, so one turn can move the streak on several.
        val x5 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) x5.testSetCell(r, c, 2)
        x5.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        x5.place(0, 3, 9)
        pump()
        check(x5.combo == 2, "two lines in one turn count as two (got ${x5.combo})")
        check(!x5.comboFlared, "a streak of two is not a rainbow step")

        // Going through a multiple of five counts, not only landing on one.
        val x6 = fresh()
        for ((r, c) in marks) x6.testSetCell(r, c, 2)
        x6.testSetCombo(4)
        for (r in listOf(0, 1)) for (c in 0 until 10) x6.testSetCell(r, c, 2)
        for (r in 3 until 10) x6.testSetCell(r, 5, 2)
        x6.testSetTray(tray(piece(bar(1)), null, null))
        x6.place(0, 2, 5)   // completes rows 0, 1 and column 5
        pump()
        check(x6.combo == 7, "a three-line break takes a streak of 4 to 7 (got ${x6.combo})")
        check(x6.comboFlared, "passing through five counts as a rainbow step")
        check(marks.all { (r, c) -> x6.testCell(r, c).colorIndex == Palette.rainbowIndex(r, c) },
            "and the board goes rainbow without the streak ever reading 5")

        // A five-line break is a rainbow step on its own, from a standing start.
        val x7 = fresh()
        for (r in 0 until 5) for (c in 0 until 9) x7.testSetCell(r, c, 2)
        x7.testSetTray(tray(piece(bar(5, vertical = true)), null, null))
        x7.place(0, 0, 9)
        pump()
        check(x7.combo == 5 && x7.comboFlared, "five lines at once is a streak of 5 straight away")
    }

    @Test
    fun comboUndoAndRelaunch() {
        // Undo puts the streak back where it was.
        val x3 = fresh()
        clearLine(x3, 0)
        clearLine(x3, 1)
        check(x3.combo == 2, "two in a row before the undo")
        x3.testSetPowerUp(PowerUp.UNDO, 1)
        x3.tapPowerUp(PowerUp.UNDO)
        pump(0.3)
        check(x3.combo == 1, "undo rewinds the streak with the move (got ${x3.combo})")
        check(!x3.comboFlared, "and the badge stops flaring")

        // It survives a relaunch, and a new game clears it.
        val x4 = model()
        x4.newGame()
        clearLine(x4, 0)
        clearLine(x4, 1)
        val saved = x4.combo
        check(model().combo == saved, "the streak survives a relaunch ($saved)")
        x4.newGame()
        check(x4.combo == 0 && model().combo == 0, "New game clears the streak")
    }
}
