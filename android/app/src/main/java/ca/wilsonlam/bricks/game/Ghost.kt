package ca.wilsonlam.bricks.game

/** A preview of the piece currently hovering over the board. Port of `Ghost` in BoardView.swift. */
data class Ghost(
    val points: Set<GridPoint>,
    val colorIndex: Int,
    /** Rows / columns that this placement would complete. */
    val completedRows: Set<Int>,
    val completedCols: Set<Int>,
) {
    companion object {
        /**
         * The preview for `piece` with its top-left on (row, col), including the lines the
         * placement would complete, or null if it doesn't fit there.
         */
        fun preview(piece: TrayPiece, row: Int, col: Int, model: GameModel): Ghost? {
            if (!model.canPlace(piece.shape, row, col)) return null

            val points = piece.shape.points.map { GridPoint(row + it.r, col + it.c) }.toSet()
            val filled = HashSet(points)
            for (r in 0 until GameModel.SIZE) for (c in 0 until GameModel.SIZE) {
                if (model.board[r][c].isFilled) filled.add(GridPoint(r, c))
            }
            val all = 0 until GameModel.SIZE
            val rows = all.filter { r -> all.all { filled.contains(GridPoint(r, it)) } }.toSet()
            val cols = all.filter { c -> all.all { filled.contains(GridPoint(it, c)) } }.toSet()
            return Ghost(points, piece.colorIndex, rows, cols)
        }
    }
}
