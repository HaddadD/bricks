package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.random.Random

/** A square on the board, by row and column. Port of `GridPoint` in Piece.swift. */
data class GridPoint(val r: Int, val c: Int)

/** The footprint of a piece, stored as a small boolean matrix. */
@Serializable
data class Shape(val grid: List<List<Boolean>>) {

    val rows: Int get() = grid.size
    val cols: Int get() = grid.firstOrNull()?.size ?: 0

    val points: List<GridPoint>
        get() {
            val out = ArrayList<GridPoint>()
            for (r in 0 until rows) for (c in 0 until cols) if (grid[r][c]) out.add(GridPoint(r, c))
            return out
        }

    val cellCount: Int get() = grid.sumOf { row -> row.count { it } }

    /** 90° clockwise rotation, used by the Rotate power-up. */
    fun rotated(): Shape {
        val new = Array(cols) { BooleanArray(rows) }
        for (r in 0 until rows) for (c in 0 until cols) if (grid[r][c]) new[c][rows - 1 - r] = true
        return Shape(new.map { it.toList() })
    }

    /**
     * Which of the nine piece kinds this is. Rotating a piece never changes its family,
     * so a given size always wears the same colour whichever way round it sits.
     *
     * 0 single · 1 two-bar · 2 three-bar · 3 four-bar · 4 five-bar
     * 5 2x2 square · 6 3x3 square · 7 three-cell corner · 8 five-cell corner
     */
    val family: Int
        get() {
            val straight = rows == 1 || cols == 1
            return when (cellCount) {
                1 -> 0
                2 -> 1
                3 -> if (straight) 2 else 7
                4 -> if (straight) 3 else 5
                5 -> if (straight) 4 else 8
                9 -> 6
                else -> 0
            }
        }

    companion object {
        fun filled(r: Int, c: Int) = Shape(List(r) { List(c) { true } })

        /** A straight bar, for tests and the shape set. */
        fun bar(length: Int, vertical: Boolean = false) =
            if (vertical) filled(length, 1) else filled(1, length)

        /** The complete 1010! piece set: 19 shapes. */
        val all: List<Shape> by lazy {
            val shapes = ArrayList<Shape>()
            // Single, plus horizontal and vertical bars of length 2...5.
            shapes.add(filled(1, 1))
            for (n in 2..5) {
                shapes.add(filled(1, n))
                shapes.add(filled(n, 1))
            }
            // Squares.
            shapes.add(filled(2, 2))
            shapes.add(filled(3, 3))
            // 2x2 corners (3 cells), all four rotations.
            var corner2 = Shape(listOf(listOf(true, true), listOf(true, false)))
            repeat(4) { shapes.add(corner2); corner2 = corner2.rotated() }
            // 3x3 corners (5 cells), all four rotations.
            var corner3 = Shape(
                listOf(listOf(true, true, true), listOf(true, false, false), listOf(true, false, false))
            )
            repeat(4) { shapes.add(corner3); corner3 = corner3.rotated() }
            shapes
        }

        fun random(random: Random = Random.Default): Shape = all.random(random)
    }
}

/** A piece sitting in the tray, waiting to be dragged onto the board. */
@Serializable
data class TrayPiece(val id: String = UUID.randomUUID().toString(), val shape: Shape) {

    /**
     * Colour follows the piece's family rather than being random, so every five-bar is
     * the same colour as every other five-bar, upright or on its side.
     */
    val colorIndex: Int get() = Palette.familyColor(shape.family)

    companion object {
        fun random(random: Random = Random.Default) = TrayPiece(shape = Shape.random(random))
    }
}
