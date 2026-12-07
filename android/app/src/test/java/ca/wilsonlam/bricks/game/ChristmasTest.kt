package ca.wilsonlam.bricks.game

import org.junit.Test

/**
 * The Christmas theme. Port of the Christmas section of tests/main.swift.
 *
 * Everything here turns [Palette.festive] on for itself: `Checks` switches it off before
 * each test, because every other test asserts the year-round palette.
 */
class ChristmasTest : Checks() {

    @Test
    fun palette() {
        check(Palette.blocks.size == Palette.YEAR_ROUND_COUNT + 2,
            "the festive pair sits after the year-round nine")
        check(Palette.blockShades.size == Palette.blocks.size,
            "and every block colour still has a bevel shade")
        check(Palette.isFestive(Palette.festiveIndex(0, 0)) && !Palette.isFestive(Palette.YEAR_ROUND_COUNT - 1),
            "isFestive splits the palette at YEAR_ROUND_COUNT")
        check(Palette.festiveIndex(0, 0) != Palette.festiveIndex(0, 1),
            "holly and pine alternate between neighbours")
        check(Palette.festiveIndex(3, 4) == Palette.festiveIndex(4, 3),
            "and band on row + col, so they read as diagonal stripes")
        check((0 until 10).flatMap { r -> (0 until 10).map { Palette.festiveIndex(r, it) } }.toSet().size == 2,
            "a festive board wears exactly two colours")
        check((0 until 200).all { !Palette.isFestive(Palette.randomBlock(avoiding = null)) },
            "a classic repaint never reaches for holly or pine")
    }

    @Test
    fun repaintsRedAndGreen() {
        Palette.festive = true

        // The whole point of the theme: two lines dress the board, where classically they
        // would settle it on one random pastel.
        val c1 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) c1.testSetCell(r, c, 2)
        val survivors = listOf(7 to 0, 7 to 1, 8 to 0)
        for ((r, c) in survivors) c1.testSetCell(r, c, 2)
        c1.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        c1.place(0, 3, 9)
        pump()
        check(survivors.all { (r, c) -> c1.testCell(r, c).colorIndex == Palette.festiveIndex(r, c) },
            "two lines turn the survivors red and green")
        check(c1.testCell(7, 0).colorIndex != c1.testCell(7, 1).colorIndex,
            "neighbouring survivors take different festive bands")

        // The five-line break paints the same red and green, not a rainbow.
        val c2 = fresh()
        for (r in 0 until 5) for (c in 0 until 9) c2.testSetCell(r, c, 2)
        for ((r, c) in listOf(7 to 0, 8 to 0)) c2.testSetCell(r, c, 2)
        c2.testSetTray(tray(piece(bar(5, vertical = true)), null, null))
        c2.place(0, 0, 9)
        pump()
        check(listOf(7 to 0, 8 to 0).all { (r, c) -> c2.testCell(r, c).colorIndex == Palette.festiveIndex(r, c) },
            "a five-line break is red and green too, not a rainbow")

        // A single line still leaves the board alone — the theme changes the colours a
        // repaint uses, not when one happens.
        val c3 = fresh()
        for (c in 0 until 9) c3.testSetCell(7, c, 5)
        c3.testSetCell(0, 0, 5)
        c3.testSetTray(tray(piece(bar(1)), null, null))
        c3.place(0, 7, 9)
        pump()
        check(c3.testCell(0, 0).colorIndex == 5, "one line does not repaint, festive or not")
    }

    @Test
    fun trayStaysPastel() {
        Palette.festive = true
        val c4 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) c4.testSetCell(r, c, 2)
        c4.testSetCell(7, 7, 2)
        c4.testSetTray(tray(piece(bar(2, vertical = true)), piece(bar(4)), null))
        c4.place(0, 3, 9)
        pump()
        check(c4.tray[1]?.colorIndex == piece(bar(4)).colorIndex,
            "tray pieces stay pastel through a festive repaint")
        check(!Palette.isFestive(piece(bar(4)).colorIndex),
            "no piece is ever dealt in holly or pine")
    }

    @Test
    fun switchingOffPutsThePastelsBack() {
        Palette.festive = true
        val c4 = fresh()
        for (r in listOf(3, 4)) for (c in 0 until 9) c4.testSetCell(r, c, 2)
        c4.testSetCell(7, 7, 2)
        c4.testSetTray(tray(piece(bar(2, vertical = true)), null, null))
        c4.place(0, 3, 9)
        pump()
        check(Palette.isFestive(c4.testCell(7, 7).colorIndex ?: -1),
            "the survivor is festive before the switch")
        c4.retheme(festive = false)
        check(c4.testCell(7, 7).colorIndex == Palette.rainbowIndex(7, 7),
            "switching off puts the pastel bands back")

        // And switching on leaves a board alone: a pastel brick might be a family colour,
        // and recolouring the lot would throw away which piece went where.
        val c5 = fresh()
        c5.testSetCell(2, 2, 6)
        c5.retheme(festive = true)
        check(c5.testCell(2, 2).colorIndex == 6, "switching on waits for the next clear")

        // A board with nothing festive on it is left alone either way.
        val c6 = fresh()
        c6.testSetCell(1, 1, 3)
        c6.retheme(festive = false)
        check(c6.testCell(1, 1).colorIndex == 3, "a pastel board survives the switch untouched")
    }
}
