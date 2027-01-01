import SwiftUI

/// A picture of the game for a How to play card: a moment from a real game, posed and drawn
/// by the game's own board, tray and badges. Being drawn rather than a saved image, it
/// follows light and dark mode and the player's language, and can't fall out of date.
struct HowToPlayScene: View {
    enum Moment { case board, scoring, combos, gifts, runningOut }

    let moment: Moment

    private var stage: Stage { Stage.of(moment) }

    var body: some View {
        GeometryReader { geo in
            let stage = stage
            let cell = cellSize(in: geo.size, stage: stage)

            VStack(spacing: 8) {
                if stage.showsScore { score(stage.model, width: cell * CGFloat(GameModel.size)) }

                BoardView(model: stage.model, cellSize: cell, ghost: stage.ghost)
                    .overlay(alignment: .topLeading) { held(stage, cell: cell) }

                if stage.framing == .bottom {
                    TrayView(
                        model: stage.model, cellSize: cell, slotWidth: geo.size.width / 3,
                        draggingIndex: stage.held == nil ? nil : 0
                    )
                }
            }
            .fixedSize()
            .padding(.vertical, 12)
            // The board fills the width, so what doesn't fit is cropped off the far edge.
            .frame(width: geo.size.width, height: geo.size.height, alignment: stage.framing.alignment)
            .background(
                LinearGradient(colors: [Theme.backgroundTop, Theme.backgroundBottom], startPoint: .top, endPoint: .bottom)
            )
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .strokeBorder(Theme.chipBorder, lineWidth: 1)
            )
        }
        .allowsHitTesting(false)
        // The card's words say everything the picture shows.
        .accessibilityHidden(true)
        // The board never mirrors, so neither does a picture of it.
        .environment(\.layoutDirection, .leftToRight)
    }

    private func cellSize(in size: CGSize, stage: Stage) -> CGFloat {
        let span = CGFloat(GameModel.size) + 0.36
        let byWidth = (size.width - 28) / span
        guard stage.framing == .whole else { return max(1, floor(min(byWidth, 40))) }
        return max(1, floor(min(byWidth, (size.height - 24 - (stage.showsScore ? 44 : 0)) / span)))
    }

    /// The score as it sits over the board, with the combo badge to its right.
    private func score(_ model: GameModel, width: CGFloat) -> some View {
        Text("\(model.score)")
            .font(.system(size: 30, weight: .heavy, design: .rounded))
            .foregroundColor(Theme.ink)
            .frame(width: width, height: 36)
            .overlay(alignment: .trailing) {
                if model.combo >= 2 {
                    ComboBadge(combo: model.combo, flared: model.comboFlared)
                        .fixedSize()
                        .padding(.trailing, 4)
                }
            }
    }

    /// The piece on its way down, just above the squares it's about to land on.
    @ViewBuilder
    private func held(_ stage: Stage, cell: CGFloat) -> some View {
        if let held = stage.held {
            let gap = max(2, cell * 0.09)
            let pad = BoardView.padding(cellSize: cell)
            PieceView(shape: held.piece.shape, colorIndex: held.piece.colorIndex, brickSize: cell - gap, gap: gap)
                .shadow(color: Theme.shadow.opacity(0.35), radius: 8, y: 6)
                .offset(x: pad + gap / 2 + (CGFloat(held.col) + held.aside) * cell,
                        y: pad + gap / 2 + (CGFloat(held.row) - 1.25) * cell)
        }
    }
}

// MARK: - The moments

/// One posed game and how to frame it.
private struct Stage {
    enum Framing {
        /// The whole board, or as much as fits from the score down, or the tray up.
        case whole, top, bottom

        var alignment: Alignment {
            switch self {
            case .whole:  return .center
            case .top:    return .top
            case .bottom: return .bottom
            }
        }
    }

    struct Held {
        let piece: TrayPiece
        let row: Int
        let col: Int
        /// How far to the side it hangs, in cells, so it doesn't hide what matters.
        var aside: CGFloat = 0.3
    }

    let model: GameModel
    let framing: Framing
    var showsScore = false
    var held: Held? = nil

    var ghost: Ghost? {
        held.flatMap { Ghost.preview(of: $0.piece, atRow: $0.row, col: $0.col, on: model) }
    }

    static func of(_ moment: HowToPlayScene.Moment) -> Stage {
        switch moment {
        case .board:      return board
        case .scoring:    return scoring
        case .combos:     return combos
        case .gifts:      return gifts
        case .runningOut: return runningOut
        }
    }

    /// A three-bar about to finish a row.
    private static let board: Stage = {
        let bar = TrayPiece(shape: shape("###"))
        return Stage(
            model: GameModel(
                posed: cells("""
                ..........
                .22.......
                .2....44..
                ......44..
                ..........
                55........
                .....777..
                88...777..
                666111...4
                00.2.....4
                """),
                tray: [bar, TrayPiece(shape: shape("##", "##")), TrayPiece(shape: shape("###", "#..", "#.."))]
            ),
            framing: .bottom,
            held: Held(piece: bar, row: 8, col: 6)
        )
    }()

    /// One brick about to finish a row and a column at once: the 19 cells the card counts.
    private static let scoring: Stage = {
        let single = TrayPiece(shape: shape("#"))
        return Stage(
            model: GameModel(
                posed: cells("""
                ....6.....
                .22.6.....
                .2..6..44.
                ....6..44.
                ....5.....
                1111.55333
                ....7.....
                .00.7...8.
                .0..7.....
                .0..5..66.
                """),
                tray: [single, nil, nil],
                score: 248
            ),
            framing: .whole,
            showsScore: true,
            held: Held(piece: single, row: 5, col: 4, aside: 1.1)
        )
    }()

    /// The fifth combo: the badge flares and the board goes rainbow.
    private static let combos = Stage(
        model: GameModel(
            posed: cells("""
            .##....##.
            .##...###.
            ....##.#..
            ##..##....
            ##.....###
            .....#....
            .###.##..#
            .#......##
            .#..##....
            ....##..#.
            """, rainbow: true),
            tray: [nil, nil, nil],
            score: 965, combo: 5, comboFlared: true
        ),
        framing: .top,
        showsScore: true
    )

    /// A two-bar about to clear the row a gift is buried in, with another still in the open.
    private static let gifts: Stage = {
        let bar = TrayPiece(shape: shape("##"))
        var board = cells("""
        ..........
        ..33......
        ..........
        .....44...
        .....44...
        77........
        77..0.....
        ....0.....
        1166660..4
        22...5...4
        """)
        board[8][3].giftMovesLeft = 4
        board[5][5].giftMovesLeft = 8
        return Stage(
            model: GameModel(
                posed: board,
                tray: [bar, TrayPiece(shape: shape("##", "#.")), TrayPiece(shape: shape("####"))]
            ),
            framing: .bottom,
            held: Held(piece: bar, row: 8, col: 7)
        )
    }()

    /// A full board and three pieces with nowhere to go, which the tray fades out.
    private static let runningOut = Stage(
        model: GameModel(
            posed: cells("""
            11.66.44.0
            .2.66.44.0
            22.1111.55
            00.3.77.77
            0.33.777.7
            .44.55.777
            1.4466.00.
            11.66.3.02
            .777.33.22
            5577.3.11.
            """),
            tray: [TrayPiece(shape: shape("###", "###", "###")), TrayPiece(shape: shape("#####")),
                   TrayPiece(shape: shape("###", "..#", "..#"))]
        ),
        framing: .bottom
    )

    /// A piece from its picture, `#` for a brick.
    private static func shape(_ rows: String...) -> Shape {
        Shape(grid: rows.map { $0.map { $0 == "#" } })
    }

    /// A board from its picture: a digit is a colour, `#` a brick in the rainbow's bands.
    private static func cells(_ picture: String, rainbow: Bool = false) -> [[Cell]] {
        picture.split(separator: "\n").enumerated().map { r, line in
            line.enumerated().map { c, mark in
                if rainbow { return Cell(colorIndex: mark == "#" ? Theme.rainbowIndex(row: r, col: c) : nil) }
                return Cell(colorIndex: mark.wholeNumberValue)
            }
        }
    }
}
