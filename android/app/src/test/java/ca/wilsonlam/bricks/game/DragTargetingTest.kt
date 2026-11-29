package ca.wilsonlam.bricks.game

import org.junit.Test

class DragTargetingTest : Checks() {

    private val ox = 20.0
    private val oy = 100.0
    private val cell = 36.0

    private fun target(
        x: Double, y: Double, rows: Int, cols: Int,
        floating: Boolean = false, room: Double = Double.POSITIVE_INFINITY, edge: Double = Double.POSITIVE_INFINITY,
    ) = DragTargeting.target(x, y, rows, cols, ox, oy, cell, floating, room, edge)

    @Test
    fun snapping() {
        val t1 = target(ox + 3 * cell + cell / 2, oy + 4 * cell + cell / 2, 1, 1)
        check(t1.row == 4 && t1.col == 3, "1x1 lands on the cell right under the finger (got $t1)")

        val t2 = target(ox + 2 * cell + 1.5 * cell, oy + 7 * cell + cell / 2, 1, 3)
        check(t2.row == 7 && t2.col == 2, "3-wide bar anchors on its left cell (got $t2)")

        val t3 = target(ox + 1.5 * cell + 8, oy + 1.5 * cell - 8, 3, 3)
        check(t3.row == 0 && t3.col == 0, "3x3 snaps to the nearest cell within a quarter-cell (got $t3)")

        val t4 = target(ox + 4 * cell, oy + 5 * cell, 2, 2)
        check(t4.row == 4 && t4.col == 3, "a 2x2 centred under the finger covers the four cells around it (got $t4)")

        val off = target(ox - 2 * cell, oy - 2 * cell, 1, 1)
        check(off.row < 0 && off.col < 0, "a finger off the board's top-left targets off the board (got $off)")
    }

    @Test
    fun floating() {
        val lift = DragTargeting.lift(cell)
        check(lift == cell * 2.9, "a floating piece rides 2.9 cells up")

        val t5 = target(ox + 3 * cell + cell / 2, oy + 4 * cell + cell / 2 + lift, 1, 1, floating = true)
        check(t5.row == 4 && t5.col == 3, "a floating 1x1 lands on the cell under the piece, not the finger (got $t5)")
        check(DragTargeting.lift(cell, floating = false) == 0.0, "no lift unless floating")

        val bottom = oy + 10 * cell
        val t6 = target(ox + cell / 2, bottom + lift - cell / 2, 1, 1, floating = true)
        check(t6.row == 9, "a floating 1x1 reaches the bottom row with the finger 2.4 cells under the board (got $t6)")

        // With 2.9 cells or more under the board (a tall phone), the lift never changes.
        val roomy = 3 * cell
        val roomyEdge = bottom + roomy
        var steady = true
        var y = oy
        while (y <= roomyEdge) {
            steady = steady && DragTargeting.lift(cell, room = roomy, toEdge = roomyEdge - y) == lift
            y += cell / 4
        }
        check(steady, "with 3 cells under the board the lift is 2.9 cells everywhere")
    }

    @Test
    fun settlesNearTheEdge() {
        // With little or no room (a tablet in landscape, the tray beside the board), a
        // piece floats fully away from the edge and settles toward the finger near it,
        // and every row stays in reach.
        val lift = DragTargeting.lift(cell)
        val bottom = oy + 10 * cell
        for (room in listOf(0.0, cell / 2, 1.5 * cell)) {
            val edge = bottom + room
            val cells = room / cell
            check(DragTargeting.lift(cell, room = room, toEdge = 6 * cell) == lift,
                "room $cells cells: full lift away from the edge")
            check(DragTargeting.lift(cell, room = room, toEdge = cell / 2) == room,
                "room $cells cells: half a cell from the edge it lifts only the room there is")
            val t7 = target(ox + cell / 2, edge - cell / 2, 1, 1, floating = true, room = room, edge = edge)
            check(t7.row == 9, "room $cells cells: a floating 1x1 reaches the bottom row (got $t7)")
            var lastY = Double.NEGATIVE_INFINITY
            var rising = true
            var y = oy
            while (y <= edge - cell / 2) {
                val top = y - DragTargeting.lift(cell, room = room, toEdge = edge - y)
                rising = rising && top >= lastY
                lastY = top
                y += 1.0
            }
            check(rising, "room $cells cells: the piece never moves up as the finger moves down")
        }
    }

    @Test
    fun ghostPreview() {
        val m = fresh()
        for (c in 0 until 8) m.testSetCell(0, c, 1)
        val p = piece(bar(2))
        val g = Ghost.preview(p, 0, 8, m)
        check(g != null && g.points == setOf(GridPoint(0, 8), GridPoint(0, 9)), "the ghost covers where the piece would go")
        check(g != null && g.completedRows == setOf(0) && g.completedCols.isEmpty(), "and highlights the row it would complete")
        check(g?.colorIndex == p.colorIndex, "in the piece's colour")
        check(Ghost.preview(p, 0, 7, m) == null, "no ghost where the piece doesn't fit")
        check(Ghost.preview(p, 0, 9, m) == null, "nor where it hangs off the board")
        check(Ghost.preview(piece(bar(1)), 5, 5, m)?.completedRows?.isEmpty() == true, "a ghost that completes nothing highlights nothing")
    }
}
