package ca.wilsonlam.bricks.game

import org.junit.Test

class PieceSetTest : Checks() {

    private val corner = Shape(listOf(listOf(true, true, true), listOf(true, false, false), listOf(true, false, false)))

    @Test
    fun pieceSet() {
        check(Shape.all.size == 19, "19 shapes, matching 1010!")
        check(
            Shape.all.map { it.cellCount }.sorted() == listOf(1, 2, 2, 3, 3, 3, 3, 3, 3, 4, 4, 4, 5, 5, 5, 5, 5, 5, 9),
            "cell counts: 1x1, bars 2-5, 2x2, 3x3, four 3-cell corners, four 5-cell corners",
        )
        check(Shape.all.contains(Shape.filled(3, 3)), "3x3 square present")
        check(Shape.all.contains(bar(5)) && Shape.all.contains(bar(5, vertical = true)), "5-bar in both orientations")
        check(corner.rotated().rotated().rotated().rotated() == corner, "four rotations return the original")
        check(Shape.all.toSet().size == 19, "all 19 shapes are distinct")
    }

    @Test
    fun rotation() {
        check(bar(5).rotated() == bar(5, vertical = true), "a horizontal bar turns upright")
        check(bar(3, vertical = true).rotated() == bar(3), "and an upright one lies down")
        val turned = corner.rotated()
        check(turned == Shape(listOf(listOf(true, true, true), listOf(false, false, true), listOf(false, false, true))),
            "a corner turns clockwise")
        val l = Shape(listOf(listOf(true, false), listOf(true, false), listOf(true, true)))
        check(l.rotated().rows == 2 && l.rotated().cols == 3, "a 3x2 shape turns into a 2x3")
    }

    @Test
    fun families() {
        // Colour is a property of the piece kind, not of the individual piece.
        check(Shape.all.map { it.family }.toSet().size == 9, "the 19 shapes fall into 9 families")
        check(bar(5).family == bar(5, vertical = true).family, "a five-bar is one family either way up")
        check(bar(2).family == bar(2, vertical = true).family, "so is a two-bar")

        var c = corner
        val families = HashSet<Int>()
        repeat(4) { families.add(c.family); c = c.rotated() }
        check(families.size == 1, "all four rotations of the five-cell corner share a family")

        check(Shape.all.map { piece(it).colorIndex }.toSet().size == 9, "the nine families map onto nine distinct colours")
        check(Palette.blocks.size >= 9 && Palette.blockShades.size == Palette.blocks.size,
            "the palette has a colour and a shade for each")
        check(piece(bar(3)).colorIndex == piece(bar(3, vertical = true)).colorIndex,
            "the same size piece is the same colour whichever orientation")
        check(piece(bar(3)).colorIndex != piece(bar(4)).colorIndex, "different sizes are different colours")
        check(piece(bar(1)).colorIndex == 8, "the single piece now wears teal")
        check(piece(corner).colorIndex == 0, "and the five-cell corner wears blush")
    }
}
