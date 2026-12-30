import Foundation
import CoreGraphics

var failures: [String] = []

/// Records a failure but prints nothing when it passes — for checks inside loops.
func check_quiet(_ condition: Bool, _ label: String) {
    if !condition {
        print("  FAIL \(label)")
        failures.append(label)
    }
}

func check(_ condition: Bool, _ label: String) {
    if condition {
        print("  ok   \(label)")
    } else {
        print("  FAIL \(label)")
        failures.append(label)
    }
}

/// Lets the model's deferred clear/flash animations complete.
func pump(_ seconds: Double = 0.6) {
    RunLoop.main.run(until: Date().addingTimeInterval(seconds))
}

func bar(_ length: Int, vertical: Bool = false) -> Shape {
    vertical
        ? Shape(grid: Array(repeating: [true], count: length))
        : Shape(grid: [Array(repeating: true, count: length)])
}

func fresh() -> GameModel {
    let m = GameModel()
    m.newGame()          // also discards any run persisted by an earlier check
    for power in PowerUp.allCases { m.testSetPowerUp(power, 0) }  // they now carry over
    m.testSetTray([nil, nil, nil])
    return m
}

// MARK: - Piece set

print("\nPiece set")
check(Shape.all.count == 19, "19 shapes, matching 1010!")
check(Shape.all.map { $0.cellCount }.sorted() == [1, 2, 2, 3, 3, 3, 3, 3, 3, 4, 4, 4, 5, 5, 5, 5, 5, 5, 9],
      "cell counts: 1x1, bars 2-5, 2x2, 3x3, four 3-cell corners, four 5-cell corners")
check(Shape.all.contains(Shape(grid: Array(repeating: Array(repeating: true, count: 3), count: 3))), "3x3 square present")
check(Shape.all.contains(bar(5)) && Shape.all.contains(bar(5, vertical: true)), "5-bar in both orientations")

let corner = Shape(grid: [[true, true, true], [true, false, false], [true, false, false]])
check(corner.rotated().rotated().rotated().rotated() == corner, "four rotations return the original")
check(Set(Shape.all.map { $0.grid.description }).count == 19, "all 19 shapes are distinct")

// Colour is a property of the piece kind, not of the individual piece.
check(Set(Shape.all.map { $0.family }).count == 9, "the 19 shapes fall into 9 families")
check(bar(5).family == bar(5, vertical: true).family, "a five-bar is one family either way up")
check(bar(2).family == bar(2, vertical: true).family, "so is a two-bar")

var corner3s = Shape(grid: [[true, true, true], [true, false, false], [true, false, false]])
var corner3Families = Set<Int>()
for _ in 0..<4 { corner3Families.insert(corner3s.family); corner3s = corner3s.rotated() }
check(corner3Families.count == 1, "all four rotations of the five-cell corner share a family")

check(Set(Shape.all.map { TrayPiece(shape: $0).colorIndex }).count == 9,
      "the nine families map onto nine distinct colours")
check(Theme.blocks.count >= 9 && Theme.blockShades.count == Theme.blocks.count,
      "the palette has a colour and a shade for each")
check(TrayPiece(shape: bar(3)).colorIndex == TrayPiece(shape: bar(3, vertical: true)).colorIndex,
      "the same size piece is the same colour whichever orientation")
check(TrayPiece(shape: bar(3)).colorIndex != TrayPiece(shape: bar(4)).colorIndex,
      "different sizes are different colours")

let singleColour = TrayPiece(shape: bar(1)).colorIndex
let corner5 = Shape(grid: [[true, true, true], [true, false, false], [true, false, false]])
check(singleColour == 8, "the single piece now wears teal")
check(TrayPiece(shape: corner5).colorIndex == 0, "and the five-cell corner wears blush")

// MARK: - Placement and scoring

print("\nPlacement and scoring")
let m1 = fresh()
m1.testSetTray([TrayPiece(shape: bar(5)), nil, nil])
check(m1.place(trayIndex: 0, atRow: 0, col: 0), "5-bar places at 0,0")
check(m1.score == 5, "score = cells placed (got \(m1.score))")
check(!m1.place(trayIndex: 0, atRow: 0, col: 0), "cannot place an already-used slot")

let m2 = fresh()
m2.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), nil])
_ = m2.place(trayIndex: 0, atRow: 0, col: 0)
_ = m2.place(trayIndex: 1, atRow: 0, col: 5)
pump()
check((0..<10).allSatisfy { !m2.testCell(row: 0, col: $0).isFilled }, "completed row clears")
check(m2.score == 20, "10 placed + 10 cleared cells, no line bonus = 20 (got \(m2.score))")

let m3 = fresh()
for r in 0..<9 { m3.testSetCell(row: r, col: 3, colorIndex: 4) }
m3.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m3.place(trayIndex: 0, atRow: 9, col: 3)
pump()
check((0..<10).allSatisfy { !m3.testCell(row: $0, col: 3).isFilled }, "completed column clears")

// Two lines at once pay exactly their cells — no multi-line bonus.
let m2b = fresh()
for c in 0..<9 { m2b.testSetCell(row: 4, col: c, colorIndex: 2) }   // row 4 needs one cell
for r in 0..<10 where r != 4 { m2b.testSetCell(row: r, col: 9, colorIndex: 2) }  // col 9 too
m2b.testSetScore(0)
m2b.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m2b.place(trayIndex: 0, atRow: 4, col: 9)
pump()
check(m2b.score == 1 + 29, "a row and column together pay 1 placed + 19 cells x1.5 = 30 (got \(m2b.score))")

// Two rows at once: 20 cells x 1.5 = 30, plus the piece.
let m2c = fresh()
for r in [3, 4] { for c in 0..<9 { m2c.testSetCell(row: r, col: c, colorIndex: 2) } }
m2c.testSetScore(0)
m2c.testSetTray([TrayPiece(shape: bar(2, vertical: true)), nil, nil])
_ = m2c.place(trayIndex: 0, atRow: 3, col: 9)
pump()
check(m2c.score == 2 + 30, "two rows at once pay 2 placed + 20 cells x1.5 = 32 (got \(m2c.score))")

// Three lines at once gets the same flat 1.5x, not a bigger one.
let m2d = fresh()
for r in [0, 1] { for c in 0..<10 { m2d.testSetCell(row: r, col: c, colorIndex: 2) } }
for r in 3..<10 { m2d.testSetCell(row: r, col: 5, colorIndex: 2) }
m2d.testSetScore(0)
m2d.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m2d.place(trayIndex: 0, atRow: 2, col: 5)
pump()
// rows 0 and 1 (20 cells) plus column 5 (10 cells, 2 already counted) = 28 cells
check(m2d.score == 1 + 42, "three lines pay 1 placed + 28 cells x1.5 = 43 (got \(m2d.score))")

// A single line is untouched, and a later single line after a multi is untouched too.
let m2e = fresh()
for c in 0..<9 { m2e.testSetCell(row: 7, col: c, colorIndex: 2) }
m2e.testSetScore(0)
m2e.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m2e.place(trayIndex: 0, atRow: 7, col: 9)
pump()
check(m2e.score == 1 + 10, "one line stays at face value: 1 placed + 10 cells (got \(m2e.score))")

// MARK: - Gifts

print("\nGift mechanic")
let m4 = fresh()
m4.testSetCell(row: 0, col: 3, colorIndex: nil, gift: true)
m4.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), nil])
check(m4.canPlace(bar(5), atRow: 0, col: 0), "a gift square is still free to build on")
_ = m4.place(trayIndex: 0, atRow: 0, col: 0)
check(m4.testCell(row: 0, col: 3).isFilled && m4.testCell(row: 0, col: 3).hasGift,
      "gift survives under the brick placed on it")
_ = m4.place(trayIndex: 1, atRow: 0, col: 5)
pump()
check(PowerUp.allCases.reduce(0) { $0 + m4.count(of: $1) } == 1, "clearing the gift's line earns one power-up")

let m5 = fresh()
m5.testSetCell(row: 5, col: 5, colorIndex: nil, gift: true)
m5.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), nil])
_ = m5.place(trayIndex: 0, atRow: 0, col: 0)
_ = m5.place(trayIndex: 1, atRow: 0, col: 5)
pump()
check(PowerUp.allCases.reduce(0) { $0 + m5.count(of: $1) } == 0, "an uncleared gift earns nothing")
check(m5.testCell(row: 5, col: 5).hasGift, "the uncleared gift stays on the board")

let m6 = fresh()
for p in PowerUp.allCases { m6.testSetPowerUp(p, PowerUp.maxPerType) }
m6.testSetCell(row: 0, col: 3, colorIndex: nil, gift: true)
m6.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), nil])
_ = m6.place(trayIndex: 0, atRow: 0, col: 0)
_ = m6.place(trayIndex: 1, atRow: 0, col: 5)
pump()
check(PowerUp.allCases.allSatisfy { m6.count(of: $0) == 5 }, "power-ups cap at 5 each")
check(m6.score == 120, "a gift won at the cap pays 100 bonus instead (got \(m6.score))")

func giftCount(_ m: GameModel) -> Int {
    var n = 0
    for r in 0..<10 { for c in 0..<10 where m.testCell(row: r, col: c).hasGift { n += 1 } }
    return n
}

let m7 = fresh()
m7.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m7.place(trayIndex: 0, atRow: 9, col: 9)
pump(0.3)
check(giftCount(m7) == 0, "no gift before the first threshold")

m7.testSetScore(400)                       // past any starting threshold (280-320)
m7.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m7.place(trayIndex: 0, atRow: 9, col: 8)
pump(0.3)
check(giftCount(m7) == 1, "a gift appears once ~300 points is passed (got \(giftCount(m7)))")

m7.testSetScore(500)                       // only ~100 further on: too soon for another
m7.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m7.place(trayIndex: 0, atRow: 9, col: 7)
pump(0.3)
check(giftCount(m7) == 1, "no second gift after only ~100 more points")

m7.testSetScore(1000)                      // past the next ~300 step
m7.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = m7.place(trayIndex: 0, atRow: 9, col: 6)
pump(0.3)
check(giftCount(m7) == 2, "a second gift appears ~300 points later (got \(giftCount(m7)))")

// MARK: - Power-ups

print("\nPower-ups")
let m8 = fresh()
m8.testSetCell(row: 5, col: 5, colorIndex: 3)
m8.testSetPowerUp(.hammer, 1)
m8.activePower = .hammer
m8.applyTargetedPower(atRow: 5, col: 5)
pump(0.4)
check(!m8.testCell(row: 5, col: 5).isFilled, "hammer smashes one brick")
check(m8.count(of: .hammer) == 0, "hammer is consumed")

let m9 = fresh()
for r in 4...6 { for c in 4...6 { m9.testSetCell(row: r, col: c, colorIndex: 2) } }
m9.testSetCell(row: 4, col: 5, colorIndex: nil, gift: true)
m9.testSetPowerUp(.bomb, 2)
m9.activePower = .bomb
m9.applyTargetedPower(atRow: 5, col: 5)      // aims
m9.applyTargetedPower(atRow: 5, col: 5)      // confirms
pump(0.4)
var remaining = 0
for r in 0..<10 { for c in 0..<10 where m9.testCell(row: r, col: c).isFilled { remaining += 1 } }
check(remaining == 0, "bomb clears a 3x3 area (got \(remaining) left)")
check(m9.count(of: .bomb) == 1, "bomb is consumed once")
check(m9.testCell(row: 4, col: 5).hasGift, "a gift under blasted bricks is not destroyed")

let m10 = fresh()
m10.testSetTray([TrayPiece(shape: bar(5)), nil, nil])
_ = m10.place(trayIndex: 0, atRow: 3, col: 0)
pump(0.3)
m10.testSetPowerUp(.undo, 1)
m10.tapPowerUp(.undo)
pump(0.3)
check(m10.score == 0 && !m10.testCell(row: 3, col: 0).isFilled, "undo rewinds the last move")
check(m10.count(of: .undo) == 0, "undo is consumed")

let m11 = fresh()
m11.testSetTray([TrayPiece(shape: bar(5)),
                 TrayPiece(shape: bar(3)),
                 TrayPiece(shape: bar(2))])
m11.testSetPowerUp(.rotate, 2)
m11.tapPowerUp(.rotate)
check(m11.activePower == .rotate, "tapping rotate arms a rotating session")
check(m11.count(of: .rotate) == 2, "arming alone does not spend the charge")

m11.rotateTray()
check(m11.tray[0]?.shape == bar(5, vertical: true)
      && m11.tray[1]?.shape == bar(3, vertical: true)
      && m11.tray[2]?.shape == bar(2, vertical: true),
      "one tap turns all three pieces together")
check(m11.count(of: .rotate) == 1, "the first turn spends one charge")

m11.rotateTray()
m11.rotateTray()
check(m11.tray[0]?.shape == bar(5, vertical: true), "three taps leave the tray a quarter turn on")
check(m11.count(of: .rotate) == 1, "extra taps in the same session are free")
check(m11.activePower == .rotate, "the session stays armed while tapping")

m11.endRotateMode()
check(m11.activePower == nil, "starting a drag ends the session")
m11.rotateTray()
check(m11.tray[0]?.shape == bar(5, vertical: true), "rotating does nothing once the session ended")
check(m11.count(of: .rotate) == 1, "and costs nothing")

// Arming then changing your mind is free.
let m11b = fresh()
m11b.testSetPowerUp(.rotate, 1)
m11b.tapPowerUp(.rotate)
m11b.tapPowerUp(.rotate)
check(m11b.activePower == nil && m11b.count(of: .rotate) == 1,
      "arming and disarming without turning costs nothing")

// A fresh session needs a charge of its own.
let m11c = fresh()
m11c.testSetTray([TrayPiece(shape: bar(3)), nil, nil])
m11c.testSetPowerUp(.rotate, 1)
m11c.tapPowerUp(.rotate)
m11c.rotateTray()
m11c.endRotateMode()
check(m11c.count(of: .rotate) == 0, "the session spent the last charge")
m11c.tapPowerUp(.rotate)
check(m11c.activePower == nil, "with none left, rotate cannot be armed again")

let m12 = fresh()
let before = m12.tray.compactMap { $0?.id }
m12.testSetPowerUp(.shuffle, 1)
m12.tapPowerUp(.shuffle)
check(m12.tray.compactMap { $0?.id } != before && m12.tray.compactMap { $0 }.count == 3, "shuffle deals three new pieces")

let m13 = fresh()
m13.testSetPowerUp(.hammer, 3)
m13.tapPowerUp(.hammer)
check(m13.activePower == .hammer, "tapping hammer arms it")
m13.tapPowerUp(.hammer)
check(m13.activePower == nil, "tapping again disarms it")
m13.testSetPowerUp(.bomb, 0)
m13.tapPowerUp(.bomb)
check(m13.activePower == nil, "an empty power-up cannot be armed")

// MARK: - Game over

print("\nGame over")
let m14 = fresh()
for r in 0..<10 { for c in 0..<10 { m14.testSetCell(row: r, col: c, colorIndex: 0) } }
m14.testSetPowerUp(.shuffle, 1)
m14.tapPowerUp(.shuffle)
pump(0.3)
check(m14.isGameOver, "full board with no fit ends the game")

// A lost game is lost: power-ups cannot be spent to dig out of it.
m14.testSetPowerUp(.bomb, 1)
m14.tapPowerUp(.bomb)
check(m14.activePower == nil, "a power-up cannot be armed once the game is over")
m14.activePower = .bomb                 // even if something forced it through
m14.applyTargetedPower(atRow: 5, col: 5)
pump(0.5)
check(m14.isGameOver, "the board stays lost")
check(m14.count(of: .bomb) == 1, "the unusable power-up is not consumed")

// ...but it carries into the next game.
m14.newGame()
check(!m14.isGameOver && m14.score == 0, "New game starts clean")
check(m14.count(of: .bomb) == 1, "power-ups carry over into the next game")
check(m14.canPlaceAnywhere(bar(1)), "the new board is empty")

// MARK: - The Worldwide board's record of a game

print("\nWorldwide record")
var runs: [RunRecord] = []
let w1 = fresh()
var snapshots: [RunRecord] = []
w1.onRunProgress = { snapshots.append($0) }
w1.onRunEnded = { runs.append($0) }
// A row of five plus another five clears one line.
w1.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), TrayPiece(shape: bar(1))])
_ = w1.place(trayIndex: 0, atRow: 0, col: 0)
_ = w1.place(trayIndex: 1, atRow: 0, col: 5)
pump(0.5)
w1.testSetPowerUp(.undo, 1)
w1.tapPowerUp(.undo)
pump(0.3)
check(runs.isEmpty && snapshots.last?.moves == 2 && snapshots.last?.lines == 1,
      "progress includes settled clears and leaves the game open")
// Give up for a new game: the game so far is sent, with the undone move still counted.
w1.newGame()
check(runs.count == 1, "a game given up part-way is sent once (got \(runs.count))")
if let r = runs.first {
    check(r.gameId == snapshots.last?.gameId, "progress and final use one game ID")
    check(r.moves == 2, "moves count every placement, undone ones too (got \(r.moves))")
    check(r.lines == 1, "lines count the undone clear too (got \(r.lines))")
    check(r.durationSeconds >= 1, "play time is at least a second")
    check(!r.gameId.isEmpty, "the game has an ID")
}
let firstId = runs.first?.gameId
w1.newGame()
check(runs.count == 1, "a new game with no moves sends nothing")

// Losing sends the game once, with its final score and a fresh ID.
let w2 = fresh()
var lost: [RunRecord] = []
w2.onRunEnded = { lost.append($0) }
w2.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = w2.place(trayIndex: 0, atRow: 9, col: 9)
pump(0.3)
for r in 0..<10 { for c in 0..<10 where !(r == 9 && c == 9) { w2.testSetCell(row: r, col: c, colorIndex: 0) } }
w2.testSetPowerUp(.shuffle, 1)
w2.tapPowerUp(.shuffle)
pump(0.3)
check(w2.isGameOver, "the board is lost")
check(lost.count == 1, "a lost game is sent once (got \(lost.count))")
check(lost.first?.score == w2.score && lost.first?.moves == 1, "with its score and moves")
check(lost.first?.gameId != firstId, "each game has its own ID")
w2.newGame()
check(lost.count == 1, "starting again after losing doesn't send it twice")

// A second piece dropped while a clear is still on screen is turned away: the cleared
// row is still full, and would otherwise be found and scored again.
print("\nPlacing during a clear")
let dc = fresh()
for c in 0..<9 { dc.testSetCell(row: 0, col: c, colorIndex: 0) }
dc.testSetTray([TrayPiece(shape: bar(1)), TrayPiece(shape: bar(1)), TrayPiece(shape: bar(1))])
check(dc.place(trayIndex: 0, atRow: 0, col: 9), "the piece that completes the row goes down")
check(!dc.place(trayIndex: 1, atRow: 5, col: 5), "a second piece during the clear is turned away")
pump(0.5)
check(dc.score == 11, "the row scores once: 1 placed + 10 cleared (got \(dc.score))")
check(dc.place(trayIndex: 1, atRow: 5, col: 5), "once the clear is done, pieces go down again")
pump(0.3)
check(dc.score == 12, "and nothing is counted twice (got \(dc.score))")

// A clear still in flight when a new game starts doesn't touch the new board.
let ng = fresh()
for c in 0..<9 { ng.testSetCell(row: 0, col: c, colorIndex: 0) }
ng.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = ng.place(trayIndex: 0, atRow: 0, col: 9)
ng.newGame()
pump(0.5)
check(ng.score == 0, "the old game's clear adds nothing to the new one (got \(ng.score))")

// Starting a game tells the game-over card to forget the last one.
let gs = fresh()
var started = 0
gs.onGameStarted = { started += 1 }
gs.newGame()
check(started == 1, "a new game is announced")

// MARK: - Dealing a playable tray

print("\nDealing")

/// Fills every square except the ones listed.
func fillBoardExcept(_ m: GameModel, free: [(Int, Int)]) {
    let open = Set(free.map { GridPoint(r: $0.0, c: $0.1) })
    for r in 0..<10 {
        for c in 0..<10 {
            m.testSetCell(row: r, col: c, colorIndex: open.contains(GridPoint(r: r, c: c)) ? nil : 2)
        }
    }
}

// A board with a single open square: only a 1x1 fits anywhere.
let d1 = fresh()
fillBoardExcept(d1, free: [(4, 4)])
check(d1.canPlaceAnywhere(bar(1)), "a 1x1 fits the single open square")
check(!d1.canPlaceAnywhere(bar(2)), "nothing larger does")

var worstCase = 0
for _ in 0..<400 {
    let deal = d1.testDeal().compactMap { $0 }
    check_quiet(deal.count == 3, "a deal is always three pieces")
    if !deal.contains(where: { d1.canPlaceAnywhere($0.shape) }) { worstCase += 1 }
}
check(worstCase == 0, "400 deals on a one-square board always include a playable piece (\(worstCase) bad)")

// Two awkward open squares that are not adjacent — still only 1x1s fit.
let d2 = fresh()
fillBoardExcept(d2, free: [(0, 0), (9, 9)])
var bad2 = 0
for _ in 0..<400 where !d2.testDeal().compactMap({ $0 }).contains(where: { d2.canPlaceAnywhere($0.shape) }) {
    bad2 += 1
}
check(bad2 == 0, "same on a two-square board (\(bad2) bad)")

// On an open board the deal is left alone — no forcing.
let d3 = fresh()
var allThreeFit = 0
for _ in 0..<200 {
    let deal = d3.testDeal().compactMap { $0 }
    if deal.allSatisfy({ d3.canPlaceAnywhere($0.shape) }) { allThreeFit += 1 }
}
check(allThreeFit == 200, "every piece fits on an empty board")

// Shuffle gets the same guarantee.
let d4 = fresh()
fillBoardExcept(d4, free: [(4, 4)])
d4.testSetPowerUp(.shuffle, 5)
var badShuffle = 0
for _ in 0..<40 {
    d4.tapPowerUp(.shuffle)
    d4.testSetPowerUp(.shuffle, 5)
    if !d4.tray.compactMap({ $0 }).contains(where: { d4.canPlaceAnywhere($0.shape) }) { badShuffle += 1 }
}
check(badShuffle == 0, "shuffling never deals three dead pieces (\(badShuffle) bad)")

// Losing is still possible — just not from the deal. Use up the tray down to a piece
// that no longer fits.
let d5 = fresh()
fillBoardExcept(d5, free: [(0, 0), (0, 1)])
d5.testSetTray([TrayPiece(shape: bar(2)), nil, nil])
_ = d5.place(trayIndex: 0, atRow: 0, col: 0)
pump()
check(d5.isGameOver || d5.tray.compactMap { $0 }.count == 3,
      "filling the last gap either ends the game or deals a fresh playable tray")

// MARK: - Milestone celebration

print("\nMilestone celebration")

func placeOne(_ m: GameModel, row: Int, col: Int) {
    m.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
    _ = m.place(trayIndex: 0, atRow: row, col: col)
    pump(0.3)
}

let k1 = fresh()
check(k1.celebrationLevel == 0, "no celebration at the start")
k1.testSetScore(998)
placeOne(k1, row: 0, col: 0)                 // 999 — still short
check(k1.milestoneScore == nil, "nothing fires below 1000")

k1.testSetScore(998)
m1Filler: do {
    k1.testSetTray([TrayPiece(shape: bar(5)), nil, nil])
    _ = k1.place(trayIndex: 0, atRow: 2, col: 0)   // 1003
    pump(0.3)
}
check(k1.milestoneScore == 1003, "crossing 1000 records the score it fired at (got \(String(describing: k1.milestoneScore)))")
check(k1.celebrationLevel == 1, "the celebration starts at full strength")
check(k1.milestoneTheme != nil && Theme.celebrations.indices.contains(k1.milestoneTheme!),
      "a celebration background is drawn")
check(Theme.celebrations.count == 7, "there are seven celebration backgrounds")

// It fades linearly over the next 200 points.
k1.testSetScore(1053)
check(abs(k1.celebrationLevel - 0.75) < 0.001, "a quarter of the way back (got \(k1.celebrationLevel))")
k1.testSetScore(1103)
check(abs(k1.celebrationLevel - 0.5) < 0.001, "halfway back at +100 (got \(k1.celebrationLevel))")
k1.testSetScore(1203)
check(k1.celebrationLevel == 0, "fully back to normal at +200")
k1.testSetScore(1500)
check(k1.celebrationLevel == 0, "and stays there")

// No re-fire until the next whole thousand.
k1.testSetScore(1500)
placeOne(k1, row: 3, col: 0)
check(k1.milestoneScore == 1003, "it does not fire again mid-thousand")

k1.testSetScore(1999)
placeOne(k1, row: 4, col: 0)                 // 2000
check(k1.milestoneScore == 2000, "the next thousand fires again (got \(String(describing: k1.milestoneScore)))")
check(k1.celebrationLevel == 1, "and starts at full strength again")

// Across many milestones the background never repeats back to back, and over time
// every one of the seven gets used.
var seen = Set<Int>()
var previous: Int? = nil
let k4 = fresh()
for step in 1...60 {
    // Clear the board each round so the placement always lands and the score is
    // only what we set plus the piece.
    for r in 0..<10 { for c in 0..<10 { k4.testSetCell(row: r, col: c, colorIndex: nil) } }
    k4.testSetScore(step * GameModel.milestoneStep - 2)
    k4.testSetTray([TrayPiece(shape: bar(5)), nil, nil])

    let before = k4.milestoneScore
    _ = k4.place(trayIndex: 0, atRow: 0, col: 0)
    pump(0.12)

    guard k4.milestoneScore != before, let now = k4.milestoneTheme else {
        check_quiet(false, "milestone \(step) did not fire")
        continue
    }
    check_quiet(now != previous, "milestone \(step) repeated the previous background")
    seen.insert(now)
    previous = now
}
check(seen.count == 7, "all seven backgrounds come up over 60 milestones (saw \(seen.count))")

// Landing exactly on the milestone counts.
let k2 = fresh()
k2.testSetScore(995)
k2.testSetTray([TrayPiece(shape: bar(5)), nil, nil])
_ = k2.place(trayIndex: 0, atRow: 0, col: 0)      // exactly 1000
pump(0.3)
check(k2.milestoneScore == 1000, "landing exactly on 1000 fires (got \(String(describing: k2.milestoneScore)))")

let k3 = fresh()
k3.testSetScore(2500)
placeOne(k3, row: 0, col: 0)
check(k3.milestoneScore == 2501, "a run starting past several thousands fires once at the current score")

// New game clears it.
k3.newGame()
check(k3.milestoneScore == nil && k3.celebrationLevel == 0, "New game clears the celebration")

// MARK: - Gift expiry

print("\nGift expiry")

let g1 = fresh()
g1.testSetCell(row: 0, col: 0, colorIndex: nil, gift: true)
check(g1.testCell(row: 0, col: 0).giftMovesLeft == 10, "a new gift starts at 10 moves")

// Each placement ticks it down one.
for expected in [9, 8, 7] {
    g1.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
    _ = g1.place(trayIndex: 0, atRow: 9, col: 9 - (9 - expected))
    pump(0.3)
    check(g1.testCell(row: 0, col: 0).giftMovesLeft == expected,
          "after a move the gift reads \(expected) (got \(String(describing: g1.testCell(row: 0, col: 0).giftMovesLeft)))")
}

// Run the remaining moves out and it should vanish.
let g2 = fresh()
g2.testSetCell(row: 0, col: 0, colorIndex: nil, gift: true)
for i in 0..<9 {
    g2.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
    _ = g2.place(trayIndex: 0, atRow: 9, col: i)
    pump(0.25)
}
check(g2.testCell(row: 0, col: 0).giftMovesLeft == 1, "the gift survives nine moves, reading 1")
g2.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = g2.place(trayIndex: 0, atRow: 9, col: 9)
pump(0.25)
check(!g2.testCell(row: 0, col: 0).hasGift, "the gift expires on the tenth move")
check(PowerUp.allCases.reduce(0) { $0 + g2.count(of: $1) } == 0, "an expired gift pays nothing")

// Claiming it in time still works.
let g3 = fresh()
g3.testSetCell(row: 0, col: 3, colorIndex: nil, gift: true)
g3.testSetTray([TrayPiece(shape: bar(5)), TrayPiece(shape: bar(5)), nil])
_ = g3.place(trayIndex: 0, atRow: 0, col: 0)
_ = g3.place(trayIndex: 1, atRow: 0, col: 5)
pump()
check(PowerUp.allCases.reduce(0) { $0 + g3.count(of: $1) } == 1, "a gift claimed in time still pays out")

// MARK: - Repainting the survivors

print("\nMulti-line repaint")

// Everything from here to the Christmas section asserts the year-round palette, so turn
// the festive theme off — it ships on, and it paints every repaint red and green.
Theme.festive = false

check(Set((0..<9).map { Theme.rainbowIndex(row: 0, col: $0) }).count == 9,
      "the rainbow runs through all nine pastels")
check((0..<200).allSatisfy { _ in !Theme.isFestive(Theme.randomBlock(avoiding: nil)) },
      "a classic repaint never reaches for holly or pine")
check(Theme.rainbowIndex(row: 3, col: 4) == Theme.rainbowIndex(row: 4, col: 3),
      "it bands on row + col, so it reads as diagonal stripes")
check((0..<200).allSatisfy { _ in Theme.randomBlock(avoiding: 3) != 3 },
      "a repaint never redraws the colour it is avoiding")

// Two rows at once: everything left standing ends up one colour.
let r1 = fresh()
for r in [3, 4] { for c in 0..<9 { r1.testSetCell(row: r, col: c, colorIndex: 2) } }
r1.testSetCell(row: 7, col: 7, colorIndex: 2)
r1.testSetCell(row: 8, col: 1, colorIndex: 5)
r1.testSetTray([TrayPiece(shape: bar(2, vertical: true)), nil, nil])
_ = r1.place(trayIndex: 0, atRow: 3, col: 9)
pump()
let left1 = r1.testCell(row: 7, col: 7).colorIndex
let left2 = r1.testCell(row: 8, col: 1).colorIndex
check(left1 != nil && left1 == left2,
      "two lines repaint every survivor the same colour (got \(String(describing: left1)) / \(String(describing: left2)))")

// One line leaves the board alone.
let r2 = fresh()
for c in 0..<9 { r2.testSetCell(row: 7, col: c, colorIndex: 2) }
r2.testSetCell(row: 0, col: 0, colorIndex: 5)
r2.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = r2.place(trayIndex: 0, atRow: 7, col: 9)
pump()
check(r2.testCell(row: 0, col: 0).colorIndex == 5, "a single line does not repaint anything")

// Five lines at once: diagonal rainbow instead of one colour.
let r3 = fresh()
for r in 0..<5 { for c in 0..<9 { r3.testSetCell(row: r, col: c, colorIndex: 2) } }
for (r, c) in [(7, 0), (7, 1), (8, 0), (9, 4)] { r3.testSetCell(row: r, col: c, colorIndex: 2) }
r3.testSetTray([TrayPiece(shape: bar(5, vertical: true)), nil, nil])
_ = r3.place(trayIndex: 0, atRow: 0, col: 9)
pump()
check([(7, 0), (7, 1), (8, 0), (9, 4)].allSatisfy {
          r3.testCell(row: $0.0, col: $0.1).colorIndex == Theme.rainbowIndex(row: $0.0, col: $0.1)
      },
      "five lines lay a rainbow over the survivors")
check(r3.testCell(row: 7, col: 0).colorIndex != r3.testCell(row: 7, col: 1).colorIndex,
      "neighbouring survivors sit in different rainbow bands")

// A board already wearing one colour always changes to a different one.
var sameAgain = 0
for round in 0..<6 {
    let r4 = fresh()
    for r in [3, 4] { for c in 0..<9 { r4.testSetCell(row: r, col: c, colorIndex: 6) } }
    r4.testSetCell(row: 7, col: 7, colorIndex: 6)
    r4.testSetTray([TrayPiece(shape: bar(2, vertical: true)), nil, nil])
    _ = r4.place(trayIndex: 0, atRow: 3, col: 9)
    pump(0.35)
    if r4.testCell(row: 7, col: 7).colorIndex == 6 { sameAgain += 1 }
    check_quiet(r4.testCell(row: 7, col: 7).colorIndex != nil, "round \(round) lost its survivor")
}
check(sameAgain == 0, "repainting a one-colour board always picks another colour (\(sameAgain) repeats)")

// The tray is not touched: a piece still wears its family colour after a repaint.
let r5 = fresh()
for r in [3, 4] { for c in 0..<9 { r5.testSetCell(row: r, col: c, colorIndex: 2) } }
r5.testSetCell(row: 7, col: 7, colorIndex: 2)
r5.testSetTray([TrayPiece(shape: bar(2, vertical: true)), TrayPiece(shape: bar(4)), nil])
_ = r5.place(trayIndex: 0, atRow: 3, col: 9)
pump()
check(r5.tray[1]?.colorIndex == TrayPiece(shape: bar(4)).colorIndex,
      "tray pieces keep their family colour through a repaint")

// MARK: - Combo streak

print("\nCombo streak")

/// One turn that clears a line: fills the row up to the last square, then plays a 1x1
/// into it. Only the placement counts as a turn.
func clearLine(_ m: GameModel, row: Int) {
    for c in 0..<9 { m.testSetCell(row: row, col: c, colorIndex: 2) }
    m.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
    _ = m.place(trayIndex: 0, atRow: row, col: 9)
    pump(0.35)
}

let x1 = fresh()
check(x1.combo == 0, "no streak at the start")
clearLine(x1, row: 0)
check(x1.combo == 1, "the first clear is not a combo yet")
clearLine(x1, row: 1)
check(x1.combo == 2, "a clear on the very next turn starts the streak at 2")
clearLine(x1, row: 2)
check(x1.combo == 3, "and keeps counting")

placeOne(x1, row: 5, col: 5)        // a turn that completes nothing
check(x1.combo == 0, "a turn that clears nothing breaks the streak")
clearLine(x1, row: 3)
check(x1.combo == 1, "and the next clear starts over at 1")

// Survivors go rainbow on the fifth combo, even though each clear is a single line.
let x2 = fresh()
for (r, c) in [(7, 0), (7, 1), (8, 0)] { x2.testSetCell(row: r, col: c, colorIndex: 2) }
for row in 0..<3 { clearLine(x2, row: row) }
check(x2.combo == 3, "three clears in a row")
check([(7, 0), (7, 1), (8, 0)].allSatisfy { x2.testCell(row: $0.0, col: $0.1).colorIndex == 2 },
      "single-line clears below the fifth leave the colours alone")

for row in 3..<5 { clearLine(x2, row: row) }
check(x2.combo == 5, "five clears in a row")
check([(7, 0), (7, 1), (8, 0)].allSatisfy {
          x2.testCell(row: $0.0, col: $0.1).colorIndex == Theme.rainbowIndex(row: $0.0, col: $0.1)
      },
      "the fifth combo turns the whole board rainbow")

// Repaint them flat again so the next rainbow is something we can actually see.
for (r, c) in [(7, 0), (7, 1), (8, 0)] { x2.testSetCell(row: r, col: c, colorIndex: 2) }
for row in 0..<4 { clearLine(x2, row: row) }
check(x2.combo == 9, "the streak keeps running past five")
check(x2.testCell(row: 7, col: 0).colorIndex == 2, "combos in between leave the board alone")
clearLine(x2, row: 4)
check(x2.combo == 10, "reaching ten")
check([(7, 0), (7, 1), (8, 0)].allSatisfy {
          x2.testCell(row: $0.0, col: $0.1).colorIndex == Theme.rainbowIndex(row: $0.0, col: $0.1)
      },
      "and every multiple of five goes rainbow again")

// Lines broken together each count, so one turn can move the streak on several.
let x5 = fresh()
for r in [3, 4] { for c in 0..<9 { x5.testSetCell(row: r, col: c, colorIndex: 2) } }
x5.testSetTray([TrayPiece(shape: bar(2, vertical: true)), nil, nil])
_ = x5.place(trayIndex: 0, atRow: 3, col: 9)
pump()
check(x5.combo == 2, "two lines in one turn count as two (got \(x5.combo))")
check(!x5.comboFlared, "a streak of two is not a rainbow step")

// Going through a multiple of five counts, not only landing on one.
let x6 = fresh()
for (r, c) in [(7, 0), (7, 1), (8, 0)] { x6.testSetCell(row: r, col: c, colorIndex: 2) }
x6.testSetCombo(4)
for r in [0, 1] { for c in 0..<10 { x6.testSetCell(row: r, col: c, colorIndex: 2) } }
for r in 3..<10 { x6.testSetCell(row: r, col: 5, colorIndex: 2) }
x6.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = x6.place(trayIndex: 0, atRow: 2, col: 5)   // completes rows 0, 1 and column 5
pump()
check(x6.combo == 7, "a three-line break takes a streak of 4 to 7 (got \(x6.combo))")
check(x6.comboFlared, "passing through five counts as a rainbow step")
check([(7, 0), (7, 1), (8, 0)].allSatisfy {
          x6.testCell(row: $0.0, col: $0.1).colorIndex == Theme.rainbowIndex(row: $0.0, col: $0.1)
      },
      "and the board goes rainbow without the streak ever reading 5")

// A five-line break is a rainbow step on its own, from a standing start.
let x7 = fresh()
for r in 0..<5 { for c in 0..<9 { x7.testSetCell(row: r, col: c, colorIndex: 2) } }
x7.testSetTray([TrayPiece(shape: bar(5, vertical: true)), nil, nil])
_ = x7.place(trayIndex: 0, atRow: 0, col: 9)
pump()
check(x7.combo == 5 && x7.comboFlared, "five lines at once is a streak of 5 straight away")

// Undo puts the streak back where it was.
let x3 = fresh()
clearLine(x3, row: 0)
clearLine(x3, row: 1)
check(x3.combo == 2, "two in a row before the undo")
x3.testSetPowerUp(.undo, 1)
x3.tapPowerUp(.undo)
pump(0.3)
check(x3.combo == 1, "undo rewinds the streak with the move (got \(x3.combo))")

// It survives a relaunch, and a new game clears it.
let x4 = GameModel()
x4.newGame()
clearLine(x4, row: 0)
clearLine(x4, row: 1)
let saved = x4.combo
check(GameModel().combo == saved, "the streak survives a relaunch (\(saved))")
x4.newGame()
check(x4.combo == 0 && GameModel().combo == 0, "New game clears the streak")

// MARK: - Christmas theme

print("\nChristmas theme")

check(Theme.blocks.count == Theme.yearRoundCount + 2,
      "the festive pair sits after the year-round nine")
check(Theme.isFestive(Theme.festiveIndex(row: 0, col: 0))
          && !Theme.isFestive(Theme.yearRoundCount - 1),
      "isFestive splits the palette at yearRoundCount")
check(Theme.festiveIndex(row: 0, col: 0) != Theme.festiveIndex(row: 0, col: 1),
      "holly and pine alternate between neighbours")
check(Theme.festiveIndex(row: 3, col: 4) == Theme.festiveIndex(row: 4, col: 3),
      "and band on row + col, so they read as diagonal stripes")
check(Set((0..<10).flatMap { r in (0..<10).map { Theme.festiveIndex(row: r, col: $0) } }).count == 2,
      "a festive board wears exactly two colours")

Theme.festive = true

// The whole point of the theme: two lines dress the board, where classically they would
// settle it on one random pastel.
let c1 = fresh()
for r in [3, 4] { for c in 0..<9 { c1.testSetCell(row: r, col: c, colorIndex: 2) } }
for (r, c) in [(7, 0), (7, 1), (8, 0)] { c1.testSetCell(row: r, col: c, colorIndex: 2) }
c1.testSetTray([TrayPiece(shape: bar(2, vertical: true)), nil, nil])
_ = c1.place(trayIndex: 0, atRow: 3, col: 9)
pump()
check([(7, 0), (7, 1), (8, 0)].allSatisfy {
          c1.testCell(row: $0.0, col: $0.1).colorIndex == Theme.festiveIndex(row: $0.0, col: $0.1)
      },
      "two lines turn the survivors red and green")
check(c1.testCell(row: 7, col: 0).colorIndex != c1.testCell(row: 7, col: 1).colorIndex,
      "neighbouring survivors take different festive bands")

// The five-line break paints the same red and green, not a rainbow.
let c2 = fresh()
for r in 0..<5 { for c in 0..<9 { c2.testSetCell(row: r, col: c, colorIndex: 2) } }
for (r, c) in [(7, 0), (8, 0)] { c2.testSetCell(row: r, col: c, colorIndex: 2) }
c2.testSetTray([TrayPiece(shape: bar(5, vertical: true)), nil, nil])
_ = c2.place(trayIndex: 0, atRow: 0, col: 9)
pump()
check([(7, 0), (8, 0)].allSatisfy {
          c2.testCell(row: $0.0, col: $0.1).colorIndex == Theme.festiveIndex(row: $0.0, col: $0.1)
      },
      "a five-line break is red and green too, not a rainbow")

// A single line still leaves the board alone — the theme changes the colours a repaint
// uses, not when one happens.
let c3 = fresh()
for c in 0..<9 { c3.testSetCell(row: 7, col: c, colorIndex: 5) }
c3.testSetCell(row: 0, col: 0, colorIndex: 5)
c3.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
_ = c3.place(trayIndex: 0, atRow: 7, col: 9)
pump()
check(c3.testCell(row: 0, col: 0).colorIndex == 5,
      "one line does not repaint, festive or not")

// The tray keeps its family colours, so a four-bar is still tellable from a five-bar.
let c4 = fresh()
for r in [3, 4] { for c in 0..<9 { c4.testSetCell(row: r, col: c, colorIndex: 2) } }
c4.testSetCell(row: 7, col: 7, colorIndex: 2)
c4.testSetTray([TrayPiece(shape: bar(2, vertical: true)), TrayPiece(shape: bar(4)), nil])
_ = c4.place(trayIndex: 0, atRow: 3, col: 9)
pump()
check(c4.tray[1]?.colorIndex == TrayPiece(shape: bar(4)).colorIndex,
      "tray pieces stay pastel through a festive repaint")
check(!Theme.isFestive(TrayPiece(shape: bar(4)).colorIndex),
      "no piece is ever dealt in holly or pine")

// Switching the theme off takes the red and green off the board in progress.
check(Theme.isFestive(c4.testCell(row: 7, col: 7).colorIndex ?? -1),
      "the survivor is festive before the switch")
c4.retheme(festive: false)
check(c4.testCell(row: 7, col: 7).colorIndex == Theme.rainbowIndex(row: 7, col: 7),
      "switching off puts the pastel bands back")

// And switching on leaves a board alone: a pastel brick might be a family colour, and
// recolouring the lot would throw away which piece went where.
let c5 = fresh()
c5.testSetCell(row: 2, col: 2, colorIndex: 6)
c5.retheme(festive: true)
check(c5.testCell(row: 2, col: 2).colorIndex == 6,
      "switching on waits for the next clear")

// The theme reaches past the bricks: the background behind everything, and the gift
// squares, which move to holly on pine so a present stays findable on a red-and-green
// board. The app's accent stays where it is — it dresses the combo pill, the banners and
// the power-up badges, which are not part of the board.
Theme.festive = true
let festiveTop = Theme.backgroundTop
let festiveBottom = Theme.backgroundBottom
let festiveGift = Theme.giftMark
Theme.festive = false
check(Theme.backgroundTop != festiveTop && Theme.backgroundBottom != festiveBottom,
      "Christmas changes the background behind the board")
check(Theme.giftMark == Theme.gift && Theme.giftMarkGlow == Theme.giftGlow,
      "off, the gift square is the ordinary pink one")
check(festiveGift != Theme.gift,
      "on, it is not — the accent itself never moves")
Theme.festive = true

// The widget is a separate process with no `Settings`, so the App Group is the only
// place it can learn the theme from.
let wasFestive = WidgetSnapshot.isFestive
WidgetSnapshot.isFestive = false
check(WidgetSnapshot.isFestive == false, "the theme is shared with the widget")
WidgetSnapshot.isFestive = true
check(WidgetSnapshot.isFestive, "and reads back on again")

// The chrome follows too: banners and toasts, and the wordmark.
Theme.festive = true
let festiveBanner = Theme.bannerTint
let festiveLogo = Theme.logoColors
let festiveButton = Theme.buttonColors
let festiveHammer = PowerUp.hammer.bannerTint
check(Set(PowerUp.allCases.map { $0.bannerTint }).count == 2,
      "every power-up's banner lands on one of the two festive colours")
check(PowerUp.hammer.bannerTint != PowerUp.bomb.bannerTint,
      "and neighbours in the bar differ")
check(PowerUp.hammer.bannerTint == festiveHammer,
      "a power-up keeps the same festive colour every time it is asked")
Theme.festive = false
check(Theme.bannerTint == Theme.gift,
      "off, an untinted banner is the ordinary accent")
check(Theme.bannerTint != festiveBanner && Theme.logoColors != festiveLogo,
      "on, the banner and the wordmark both change")
check(festiveLogo.count == 2 && Theme.logoColors.count == 2,
      "the wordmark runs through two colours either way — red to green, or pink to periwinkle")
check(Theme.buttonColors != festiveButton,
      "the filled buttons change with it")
check(festiveButton == [Theme.festiveBanner(0), Theme.festiveBanner(1)],
      "wearing the same holly and pine as the banners, deep enough to carry white text")
check(Set(PowerUp.allCases.map { $0.bannerTint }).count == PowerUp.allCases.count,
      "and each power-up is back to a banner colour of its own")
Theme.festive = true
WidgetSnapshot.isFestive = wasFestive

// MARK: - Sound

print("\nSound")

// The four effects that are recordings rather than notes. The test checks the files are
// there and are really MP3s, since a missing clip is silent at runtime rather than loud.
check(Set(Sound.Clip.allCases.map(\.rawValue)).count == Sound.Clip.allCases.count,
      "every clip names its own file")

for clip in Sound.Clip.allCases {
    let path = "BRICKS/Sounds/\(clip.rawValue).mp3"
    guard let data = FileManager.default.contents(atPath: path) else {
        check(false, "\(clip.rawValue).mp3 is in BRICKS/Sounds")
        continue
    }
    check(data.count > 1024, "\(clip.rawValue).mp3 is in BRICKS/Sounds and has audio in it")
    // Either an ID3 tag or a bare MPEG frame header.
    let head = [UInt8](data.prefix(3))
    let isMP3 = head.starts(with: [0x49, 0x44, 0x33]) || (head.first == 0xFF && (head[1] & 0xE0) == 0xE0)
    check_quiet(isMP3, "\(clip.rawValue).mp3 really is an MP3")
}

// A clip that is not copied into the app is a clip that never plays, so the project has
// to carry the folder.
let pbx = (try? String(contentsOfFile: "BRICKS.xcodeproj/project.pbxproj", encoding: .utf8)) ?? ""
check(pbx.contains("/* Sounds in Resources */,"), "the Sounds folder is in the Resources build phase")
check(pbx.contains("lastKnownFileType = folder; path = Sounds;"),
      "...as a folder reference, so a new clip comes along without touching the project")

/// Normalised magnitude of frequency `freq` in a slice of the waveform — enough to ask
/// "is this note in there" without a full FFT.
func tone(_ samples: [Float], _ freq: Double, from: Double, to: Double) -> Double {
    let rate = Sound.testSampleRate
    let first = max(0, Int(from * rate))
    let last = min(samples.count, Int(to * rate))
    guard last > first else { return 0 }

    var re = 0.0, im = 0.0
    for i in first..<last {
        let t = Double(i) / rate
        re += Double(samples[i]) * cos(2 * .pi * freq * t)
        im += Double(samples[i]) * sin(2 * .pi * freq * t)
    }
    return (re * re + im * im).squareRoot() / Double(last - first)
}

func peak(_ samples: [Float]) -> Float { samples.map { abs($0) }.max() ?? 0 }

// The 1000-point milestone is the one effect still synthesised, so it is still checked
// by looking at the waveform.
let party = Sound.testMilestoneSamples()
check(peak(party) > 0.05, "the milestone renders an audible waveform (peak \(peak(party)))")
check(peak(party) < 1.0, "the milestone stays inside full scale, so nothing clips (peak \(peak(party)))")
check(tone(party, 1318.51, from: 0.25, to: 0.5) > 10 * tone(party, 1400, from: 0.25, to: 0.5),
      "the fanfare reaches E6 rather than drifting off the scale")
// 600 Hz sits between the chord's C5 and E5 and is a harmonic of neither, so it stands
// in for "nothing on that pitch".
check(tone(party, 523.25, from: 0.9, to: 1.4) > 5 * tone(party, 600, from: 0.9, to: 1.4),
      "and settles onto the held chord's root")


// MARK: - Arming the bomb

print("\nBomb confirmation")
let b1 = fresh()
for r in 4...6 { for c in 4...6 { b1.testSetCell(row: r, col: c, colorIndex: 2) } }
b1.testSetPowerUp(.bomb, 1)
b1.tapPowerUp(.bomb)
check(b1.powerHint == PowerUp.bomb.targetHint, "an armed bomb asks you to pick a square")

b1.applyTargetedPower(atRow: 5, col: 5)
pump(0.4)
check(b1.bombAim == GridPoint(r: 5, c: 5), "the first tap aims the bomb")
check(b1.testCell(row: 5, col: 5).isFilled, "the first tap blasts nothing")
check(b1.count(of: .bomb) == 1, "the first tap spends nothing")
check(b1.activePower == .bomb, "the bomb stays armed while it is aimed")
check(b1.powerHint == "Tap the tick to set it off", "an aimed bomb asks to be confirmed")

b1.applyTargetedPower(atRow: 5, col: 8)
pump(0.3)
check(b1.bombAim == GridPoint(r: 5, c: 8), "a tap elsewhere moves the aim")
check(b1.count(of: .bomb) == 1, "moving the aim spends nothing")
check(b1.testCell(row: 5, col: 5).isFilled, "moving the aim blasts nothing")

b1.applyTargetedPower(atRow: 5, col: 5)      // re-aims
b1.applyTargetedPower(atRow: 5, col: 5)      // confirms
pump(0.5)
check(b1.count(of: .bomb) == 0, "a second tap on the aimed square spends the bomb")
check(!b1.testCell(row: 5, col: 5).isFilled, "the second tap is what blasts")
check(b1.bombAim == nil, "the aim clears once it has gone off")
check(b1.activePower == nil, "the bomb disarms once it has gone off")

// Aiming over bare board shows the footprint but has nothing to confirm.
let b2 = fresh()
b2.testSetPowerUp(.bomb, 1)
b2.tapPowerUp(.bomb)
b2.applyTargetedPower(atRow: 1, col: 1)
b2.applyTargetedPower(atRow: 1, col: 1)
pump(0.4)
check(b2.bombAim == GridPoint(r: 1, c: 1), "an aim over empty board still shows")
check(b2.bombBlast(atRow: 1, col: 1).isEmpty, "...with nothing in range")
check(b2.count(of: .bomb) == 1, "an aim with nothing under it cannot be confirmed")

// Changing your mind costs nothing.
let b3 = fresh()
b3.testSetCell(row: 2, col: 2, colorIndex: 1)
b3.testSetPowerUp(.bomb, 1)
b3.tapPowerUp(.bomb)
b3.applyTargetedPower(atRow: 2, col: 2)
b3.cancelPower()
check(b3.bombAim == nil && b3.activePower == nil, "cancelling drops the aim")
check(b3.count(of: .bomb) == 1, "cancelling an aimed bomb costs nothing")
check(b3.testCell(row: 2, col: 2).isFilled, "cancelling an aimed bomb blasts nothing")

let b4 = fresh()
for r in 0..<10 { for c in 0..<10 { b4.testSetCell(row: r, col: c, colorIndex: 0) } }
check(b4.bombBlast(atRow: 5, col: 5).count == 9, "a blast in the middle takes 9 bricks")
check(b4.bombBlast(atRow: 0, col: 0).count == 4,
      "a blast in the corner is clipped to 4 (got \(b4.bombBlast(atRow: 0, col: 0).count))")


// MARK: - Undo hands the same pieces back

print("\nUndo")
let u1 = fresh()
let held: [TrayPiece?] = [TrayPiece(shape: bar(2)), nil, nil]
u1.testSetTray(held)
u1.testSetPowerUp(.undo, 1)
_ = u1.place(trayIndex: 0, atRow: 0, col: 0)
pump(0.4)
let dealt = u1.tray.compactMap { $0 }.map(\.id)
check(dealt.count == 3, "placing the last piece deals three more")

u1.tapPowerUp(.undo)
pump(0.3)
check(u1.tray.compactMap { $0 }.map(\.id) == [held[0]!.id], "undo gives back the very piece that was played")
check(!u1.testCell(row: 0, col: 0).isFilled, "undo takes the piece off the board")

_ = u1.place(trayIndex: 0, atRow: 4, col: 4)
pump(0.4)
check(u1.tray.compactMap { $0 }.map(\.id) == dealt, "the deal an undo took back comes round again")

// Shuffling is a request for new pieces, so it throws the held deal away.
let u2 = fresh()
u2.testSetTray([TrayPiece(shape: bar(2)), nil, nil])
u2.testSetPowerUp(.undo, 1)
u2.testSetPowerUp(.shuffle, 1)
_ = u2.place(trayIndex: 0, atRow: 0, col: 0)
pump(0.4)
let dropped = u2.tray.compactMap { $0 }.map(\.id)
u2.tapPowerUp(.undo)
pump(0.3)
u2.tapPowerUp(.shuffle)
pump(0.3)
check(u2.tray.compactMap { $0 }.map(\.id) != dropped, "shuffling drops the deal an undo was holding")

// However the board has changed in the meantime, the tray that comes out is playable.
let u3 = fresh()
u3.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
u3.testSetPowerUp(.undo, 1)
_ = u3.place(trayIndex: 0, atRow: 9, col: 9)
pump(0.4)
u3.tapPowerUp(.undo)
pump(0.3)
// Leave three holes in a corner, so only the smallest pieces can go anywhere.
for r in 0..<10 { for c in 0..<10 { u3.testSetCell(row: r, col: c, colorIndex: 0) } }
for hole in [(0, 0), (0, 1), (1, 0)] { u3.testSetCell(row: hole.0, col: hole.1, colorIndex: nil) }
_ = u3.place(trayIndex: 0, atRow: 0, col: 0)
pump(0.4)
check(u3.tray.compactMap { $0 }.contains { u3.canPlaceAnywhere($0.shape) },
      "a held deal that no longer fits is dropped rather than handed over dead")

// Undo while a clear is still playing out would land under the animation finishing.
let u4 = fresh()
u4.testSetTray([TrayPiece(shape: bar(1)), nil, nil])
for c in 0..<9 { u4.testSetCell(row: 0, col: c, colorIndex: 1) }
u4.testSetPowerUp(.undo, 1)
_ = u4.place(trayIndex: 0, atRow: 0, col: 9)
u4.tapPowerUp(.undo)
check(u4.count(of: .undo) == 1, "undo mid-clear is ignored rather than fighting the animation")
pump(0.6)
check(!u4.testCell(row: 0, col: 0).isFilled, "the clear still finishes")
u4.tapPowerUp(.undo)
pump(0.3)
check(u4.count(of: .undo) == 0, "undo works once the clear has finished")
check(u4.testCell(row: 0, col: 0).isFilled, "...and puts the cleared line back")


// MARK: - Drag targeting

print("\nDrag targeting")
let origin = CGPoint(x: 20, y: 100)
let cell: CGFloat = 36
let t1 = DragTargeting.target(
    finger: CGPoint(x: 20 + 3 * cell + cell / 2, y: 100 + 4 * cell + cell / 2),
    shapeRows: 1, shapeCols: 1, gridOrigin: origin, cellSize: cell)
check(t1.row == 4 && t1.col == 3, "1x1 lands on the cell right under the finger (got \(t1))")

let t2 = DragTargeting.target(
    finger: CGPoint(x: 20 + 2 * cell + 1.5 * cell, y: 100 + 7 * cell + cell / 2),
    shapeRows: 1, shapeCols: 3, gridOrigin: origin, cellSize: cell)
check(t2.row == 7 && t2.col == 2, "3-wide bar anchors on its left cell (got \(t2))")

let t3 = DragTargeting.target(
    finger: CGPoint(x: 20 + 1.5 * cell + 8, y: 100 + 1.5 * cell - 8),
    shapeRows: 3, shapeCols: 3, gridOrigin: origin, cellSize: cell)
check(t3.row == 0 && t3.col == 0, "3x3 snaps to the nearest cell within a quarter-cell (got \(t3))")

let t4 = DragTargeting.target(
    finger: CGPoint(x: 20 + 4 * cell, y: 100 + 5 * cell),
    shapeRows: 2, shapeCols: 2, gridOrigin: origin, cellSize: cell)
check(t4.row == 4 && t4.col == 3, "a 2x2 centred under the finger covers the four cells around it (got \(t4))")

let lift = DragTargeting.lift(cellSize: cell)
let t5 = DragTargeting.target(
    finger: CGPoint(x: 20 + 3 * cell + cell / 2, y: 100 + 4 * cell + cell / 2 + lift),
    shapeRows: 1, shapeCols: 1, gridOrigin: origin, cellSize: cell, floating: true)
check(t5.row == 4 && t5.col == 3, "a floating 1x1 lands on the cell under the piece, not the finger (got \(t5))")
check(DragTargeting.lift(cellSize: cell, floating: false) == 0, "no lift unless floating")

let bottom = origin.y + 10 * cell
let t6 = DragTargeting.target(
    finger: CGPoint(x: 20 + cell / 2, y: bottom + lift - cell / 2),
    shapeRows: 1, shapeCols: 1, gridOrigin: origin, cellSize: cell, floating: true)
check(t6.row == 9, "a floating 1x1 reaches the bottom row with the finger 2.4 cells under the board (got \(t6))")

// With 2.9 cells or more under the board (a tall iPhone), the lift never changes.
let roomy = 3 * cell, roomyEdge = bottom + roomy
for y in stride(from: origin.y, through: roomyEdge, by: cell / 4) {
    check_quiet(DragTargeting.lift(cellSize: cell, room: roomy, toEdge: roomyEdge - y) == lift,
                "with room the lift stays 2.9 cells at y \(y)")
}
check(true, "with 3 cells under the board the lift is 2.9 cells everywhere")

// With little or no room (the Duo, a wide iPad or Mac window, the tray beside the board),
// a piece floats fully away from the edge and settles toward the finger near it, and
// every row stays in reach.
for room in [0, cell / 2, 1.5 * cell] {
    let edge = bottom + room
    check(DragTargeting.lift(cellSize: cell, room: room, toEdge: 6 * cell) == lift,
          "room \(room / cell) cells: full lift away from the edge")
    check(DragTargeting.lift(cellSize: cell, room: room, toEdge: cell / 2) == room,
          "room \(room / cell) cells: half a cell from the edge it lifts only the room there is")
    let t7 = DragTargeting.target(
        finger: CGPoint(x: 20 + cell / 2, y: edge - cell / 2),
        shapeRows: 1, shapeCols: 1, gridOrigin: origin, cellSize: cell, floating: true, room: room, edge: edge)
    check(t7.row == 9, "room \(room / cell) cells: a floating 1x1 reaches the bottom row (got \(t7))")
    var lastY = -CGFloat.infinity
    var rising = true
    for y in stride(from: origin.y, through: edge - cell / 2, by: 1) {
        let top = y - DragTargeting.lift(cellSize: cell, room: room, toEdge: edge - y)
        rising = rising && top >= lastY
        lastY = top
    }
    check(rising, "room \(room / cell) cells: the piece never moves up as the finger moves down")
}

// MARK: - Placement cursor (Apple TV, Apple Watch)

print("\nPlacement cursor")
var pc = PlacementCursor(rows: 1, cols: 5, boardSize: 10)
check(pc.row == 4 && pc.col == 2, "a 1x5 bar starts centred (got \(pc.row),\(pc.col))")
pc.move(rows: 0, cols: -9)
check(pc.col == 0, "moving left stops at the edge (got col \(pc.col))")
pc.move(rows: 0, cols: 99)
check(pc.col == 5, "moving right keeps the whole bar on the board (got col \(pc.col))")
pc.move(rows: -1, cols: 0)
check(pc.row == 3 && pc.col == 5, "moving up one row (got \(pc.row),\(pc.col))")

var pc3 = PlacementCursor(rows: 3, cols: 3, boardSize: 10)
pc3.centre(onRow: 0, col: 9)
check(pc3.row == 0 && pc3.col == 7, "tap-to-aim near a corner clamps the 3x3 onto the board (got \(pc3.row),\(pc3.col))")
pc3.centre(onRow: 5, col: 5)
check(pc3.row == 4 && pc3.col == 4, "tap-to-aim centres the 3x3 on the tapped cell (got \(pc3.row),\(pc3.col))")
check(pc3.covers(row: 6, col: 4) && !pc3.covers(row: 7, col: 4), "covers() matches the footprint")

var aim = PlacementCursor(rows: 1, cols: 1, boardSize: 10)
aim.centre(onRow: 9, col: 0)
check(aim.row == 9 && aim.col == 0, "a 1x1 target can reach the bottom-left corner")


// MARK: - Saving the run in progress

print("\nPersistence")

// Each GameModel reads/writes the same UserDefaults, so a second instance stands in
// for relaunching the app.
let p1 = GameModel()
p1.newGame()
p1.testSetTray([TrayPiece(shape: bar(4)), TrayPiece(shape: bar(2)), nil])
_ = p1.place(trayIndex: 0, atRow: 6, col: 2)
pump(0.3)
p1.testSetPowerUp(.bomb, 4)
p1.testSetCell(row: 1, col: 1, colorIndex: nil, gift: true)
_ = p1.place(trayIndex: 1, atRow: 8, col: 0)   // a real move, which is what triggers a save
pump(0.3)
let savedScore = p1.score

let p2 = GameModel()             // simulates a relaunch
check(p2.score == savedScore, "score survives a relaunch (\(p2.score) vs \(savedScore))")
check((2...5).allSatisfy { p2.testCell(row: 6, col: $0).isFilled }, "placed bricks survive a relaunch")
check(p2.testCell(row: 1, col: 1).hasGift, "an unclaimed gift survives a relaunch")
check(p2.count(of: .bomb) == 4, "power-up counts survive a relaunch (got \(p2.count(of: .bomb)))")
check(p2.tray.compactMap { $0 }.count == p1.tray.compactMap { $0 }.count, "the tray survives a relaunch")
check(p2.milestoneScore == p1.milestoneScore, "the milestone state survives a relaunch")

let p3 = GameModel()
p3.newGame()
let p4 = GameModel()
check(p4.score == 0 && !p4.testCell(row: 6, col: 2).isFilled, "New game clears the saved run")

// iPhone and Apple Watch hand each other the game: the newer save wins.
let phoneGame = GameModel()
phoneGame.newGame()
phoneGame.testSetTray([TrayPiece(shape: bar(3)), nil, nil])
_ = phoneGame.place(trayIndex: 0, atRow: 4, col: 0)
pump(0.3)
let phoneSave = phoneGame.savedGame!
let watchGame = GameModel()
watchGame.newGame()
check(!watchGame.adopt(phoneSave, savedAt: .distantPast, best: 0), "an older game from the other device is ignored")
check(watchGame.score == 0, "ignoring it leaves this game alone")
check(watchGame.adopt(phoneSave, savedAt: Date().addingTimeInterval(60), best: 0), "a newer game from the other device is taken over")
check(watchGame.score == phoneGame.score && watchGame.testCell(row: 4, col: 1).isFilled,
      "the board and score carry over (score \(watchGame.score) vs \(phoneGame.score))")
check(!watchGame.adopt(Data("not a game".utf8), savedAt: Date().addingTimeInterval(120), best: 0),
      "a garbled game from the other device is ignored")
check(GameModel().score == phoneGame.score, "a taken-over game is saved here too")

// A save from an older build must not wedge the app.
UserDefaults.standard.set(Data("not a game".utf8), forKey: "bricks.savedGame")
let p5 = GameModel()
check(p5.score == 0 && p5.tray.compactMap { $0 }.count == 3, "a corrupt save falls back to a fresh game")

// Game Center catalog: what App Store Connect accepts.
let totalPoints = Achievement.allCases.map(\.info.points).reduce(0, +)
check(totalPoints <= 1000, "achievements total \(totalPoints) of Game Center's 1,000 points")
check(Achievement.allCases.allSatisfy { (1...100).contains($0.info.points) }, "every achievement is worth 1-100 points")
let allIDs = Achievement.allCases.map(\.id) + Leaderboard.allCases.map(\.id) + Challenge.allCases.map(\.id) + [GameActivity.id]
check(Set(allIDs).count == allIDs.count, "Game Center ids are unique (\(allIDs.count))")
check(allIDs.allSatisfy { $0.count <= 100 }, "Game Center ids fit in 100 characters")
check(allIDs.allSatisfy { $0.allSatisfy { $0.isLetter || $0.isNumber || $0 == "_" || $0 == "." } },
      "Game Center ids use only letters, digits, underscores and periods")
check(Achievement.allCases.allSatisfy { $0.info.name.count <= 30 }, "achievement names fit in 30 characters")
check(PlayerStats.celebrationCount == Theme.celebrations.count, "Light Show counts every celebration colour")
check(Achievement.allCases.allSatisfy { Achievement.palette[$0.info.color] != nil }, "every badge colour is in the palette")

// Achievement rules, event by event.
var ps = PlayerStats()
func feed(_ events: [GameEvent], day: String = "2026-10-30", device: String = "iphone") {
    for e in events { ps.record(e, device: device, day: day) }
}
func done(_ a: Achievement) -> Bool { a.percent(ps) >= 100 }
feed([.placed(family: 0), .missed, .score(1)])
check(done(.pieces1) && !done(.lines1) && done(.iPhone) && !done(.iPad), "a first piece earns First Brick and the device")
feed([.placed(family: 1), .cleared(rows: 1, cols: 1, gifts: 0, filled: 30, emptied: false, points: 42), .score(60)])
check(done(.lines1) && done(.double) && done(.crossroads) && !done(.triple), "a row and a column at once: Double and Crossroads")
check(Achievement.lines50.percent(ps) == 4, "Tidy shows progress (2 of 50 lines)")
for _ in 0..<4 { feed([.placed(family: 2), .cleared(rows: 1, cols: 0, gifts: 0, filled: 20, emptied: false, points: 13)]) }
check(done(.streak5), "five clearing pieces in a row: On a Roll")
feed([.placed(family: 0), .missed])
check(ps.game.streak == 0 && ps.bestStreak == 5, "a piece that clears nothing ends the streak, keeping the best")
feed([.placed(family: 3), .cleared(rows: 1, cols: 0, gifts: 2, filled: 74, emptied: true, points: 14)])
check(done(.closeCall) && done(.cleanSlate), "a clear from a nearly full board that empties it")
for f in 4...8 { feed([.placed(family: f), .missed]) }
check(done(.fullSet), "all nine kinds of piece in one game: Full Set")
feed([.score(2600)])
check(done(.purist) && done(.score2500) && !done(.score5000), "2,500 without power-ups: Purist")
feed([.usedPowerUp("bomb", bricks: 9)])
check(done(.bomb), "using the bomb: Bomb")
for p in ["hammer", "shuffle", "rotate", "undo"] { feed([.usedPowerUp(p, bricks: 1)]) }
check(done(.toolbox), "all five power-ups in one game: Toolbox")
feed([.giftClaimed(stock: [5, 5, 5, 5, 4])])
check(!done(.fullyStocked) && done(.gift1), "one power-up short isn't Fully Stocked")
feed([.giftClaimed(stock: [5, 5, 5, 5, 5])])
check(done(.fullyStocked), "five of everything: Fully Stocked")
feed([.gameOver, .newGame])
check(ps.games == 1 && ps.game == PlayerStats.GameStats(), "game over then a new game counts one game")
feed([.newGame])
check(ps.games == 1, "an untouched board doesn't count as a game")
feed([.placed(family: 0), .newGame])
check(ps.games == 2, "an abandoned game with a piece on it counts")
feed([.score(100)])
check(ps.bestScore == 2600, "a lower score doesn't lower the best")
feed([.placed(family: 0)], day: "2026-10-31", device: "mac")
check(ps.days.count == 2 && done(.mac), "a second day and a second device")
for i in 0..<7 { feed([.celebration(i)]) }
check(done(.lightShow), "every celebration colour: Light Show")
check(Leaderboard.highScore.value(ps) == 100 && Leaderboard.lifetimeLines.value(ps) == ps.lines,
      "leaderboards take this game's score and lifetime lines")

// GameModel reports what happened, in order.
let em = GameModel()
em.newGame()
var heard: [GameEvent] = []
em.onEvent = { heard.append($0) }
for c in 0..<9 { em.testSetCell(row: 0, col: c, colorIndex: 1) }
em.testSetTray([TrayPiece(shape: bar(1)), TrayPiece(shape: bar(1)), nil])
em.place(trayIndex: 0, atRow: 0, col: 9)
pump()
check(heard.first == .placed(family: 0), "placing reports the piece's family")
check(heard.contains(.cleared(rows: 1, cols: 0, gifts: 0, filled: 10, emptied: true, points: 11)),
      "a clear reports its lines, the squares filled and the emptied board (\(heard))")
check(heard.contains(.score(11)), "the turn reports the score")
heard = []
em.place(trayIndex: 1, atRow: 5, col: 5)
pump()
check(heard.prefix(2) == [.placed(family: 0), .missed], "a piece that clears nothing reports a miss")

// App Store version gate: numeric, part by part.
check(AppVersion.isOlder("1.6", than: "1.7"), "1.6 is older than 1.7")
check(AppVersion.isOlder("1.9", than: "1.10"), "1.9 is older than 1.10")
check(!AppVersion.isOlder("1.6", than: "1.6.0"), "1.6 is the same as 1.6.0")
check(!AppVersion.isOlder("1.7", than: "1.6.9"), "1.7 is newer than 1.6.9")
check(AppVersion.isOlder("1.6", than: "1.6.1"), "1.6 is older than 1.6.1")
check(AppVersion.mustUpdate(installed: "1.7", store: "1.7.1", storeMinimumOS: "13.0", deviceOS: "13.7.8"),
      "an older copy must update when the device can run the new one")
check(!AppVersion.mustUpdate(installed: "1.7", store: "1.7", storeMinimumOS: "13.0", deviceOS: "13.7.8"),
      "the current version plays")
check(!AppVersion.mustUpdate(installed: "1.7.1", store: "1.7", storeMinimumOS: nil, deviceOS: "26.0"),
      "a copy newer than the store (store not caught up yet) plays")
check(!AppVersion.mustUpdate(installed: "1.7", store: "1.8", storeMinimumOS: "14.0", deviceOS: "13.7.8"),
      "a store version that needs a newer OS than the device runs never blocks")
check(AppVersion.mustUpdate(installed: "1.7", store: "1.8", storeMinimumOS: nil, deviceOS: "13.7.8"),
      "with no minimum OS listed, an older copy must update")

print("\n\(failures.isEmpty ? "All checks passed" : "\(failures.count) FAILED: \(failures)")")
exit(failures.isEmpty ? 0 : 1)
