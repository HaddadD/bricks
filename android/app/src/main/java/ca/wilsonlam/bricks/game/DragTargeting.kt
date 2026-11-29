package ca.wilsonlam.bricks.game

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure geometry for translating a finger position into a board coordinate. A direct port
 * of DragTargeting.swift; every length is in the same unit (pixels on Android).
 */
object DragTargeting {

    /**
     * How far above the finger a floating piece is drawn, when the player has turned
     * "Float pieces" on, so the hand doesn't cover it or the square it will land on.
     *
     * - `room`: the space between the board and the bottom edge of the game.
     * - `toEdge`: how far the finger is from that edge.
     *
     * The piece floats 2.9 cells up. With that much room under the board, the finger can
     * always carry it to the bottom row and it never changes. With less (a tablet in
     * landscape, where the tray sits beside the board), the piece settles back toward the
     * finger as the finger nears the edge, down to the room there is. At half a cell from
     * the edge it's exactly `room` up, which puts a one-row piece on the bottom row, so
     * every row stays in reach.
     */
    fun lift(
        cellSize: Double,
        floating: Boolean = true,
        room: Double = Double.POSITIVE_INFINITY,
        toEdge: Double = Double.POSITIVE_INFINITY,
    ): Double {
        if (!floating) return 0.0
        val full = cellSize * 2.9
        val settled = max(0.0, min(full, room))
        return min(full, max(settled, toEdge - cellSize / 2))
    }

    data class Target(val row: Int, val col: Int)

    /**
     * Top-left board cell that the dragged piece's bounding box currently sits on. The
     * piece is drawn centred under the finger, or `lift` above it when floating.
     */
    fun target(
        fingerX: Double,
        fingerY: Double,
        shapeRows: Int,
        shapeCols: Int,
        gridOriginX: Double,
        gridOriginY: Double,
        cellSize: Double,
        floating: Boolean = false,
        room: Double = Double.POSITIVE_INFINITY,
        edge: Double = Double.POSITIVE_INFINITY,
    ): Target {
        val centerY = fingerY - lift(cellSize, floating, room, edge - fingerY)
        val originX = fingerX - shapeCols * cellSize / 2
        val originY = centerY - shapeRows * cellSize / 2

        val col = roundHalfAway((originX - gridOriginX) / cellSize).toInt()
        val row = roundHalfAway((originY - gridOriginY) / cellSize).toInt()
        return Target(row, col)
    }

    /** Swift's `rounded()`: halves go away from zero (Kotlin's `round` goes to even). */
    internal fun roundHalfAway(x: Double): Double =
        if (x >= 0) floor(x + 0.5) else -floor(-x + 0.5)
}
