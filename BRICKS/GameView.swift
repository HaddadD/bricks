import SwiftUI

private struct DragInfo: Equatable {
    var trayIndex: Int
    var location: CGPoint
}

/// A piece, or a hammer or bomb's target, being moved around the board with Apple TV's
/// remote. `trayIndex` is nil when aiming a power-up.
private struct Placing: Equatable {
    var trayIndex: Int?
    var cursor: PlacementCursor
}

/// The game on every platform except Apple Watch, which has `WatchGameView`.
struct GameView: View {
    @ObservedObject var settings: Settings
    @ObservedObject var model: GameModel
    @EnvironmentObject private var gameCenter: GameCenter

    @State private var gridFrame: CGRect = .zero
    /// The game's area inside the safe area, which the room under the board is measured in.
    @State private var gameSize: CGSize = .zero
    @State private var drag: DragInfo? = nil
    @State private var placing: Placing? = nil
    @FocusState private var boardFocused: Bool
    @State private var confirmingNewGame = false
    #if os(iOS)
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var sensoryPlayer = SensoryPlayer.shared
    #endif
    #if DEBUG
    /// `-settings` opens the sheet straight away, for inspecting it without tapping.
    @State private var showingSettings = ProcessInfo.processInfo.arguments.contains("-settings")
    #else
    @State private var showingSettings = false
    #endif

    private var scale: CGFloat { Platform.uiScale }
    private var usesRemote: Bool { Platform.input == .remote }
    /// While the remote is moving something on the board, everything else is off limits,
    /// so the remote's arrows can't wander out of the board.
    private var controlsLocked: Bool { usesRemote && (placing != nil || model.isGameOver) }

    var body: some View {
        GeometryReader { geo in
            let wide = Self.isWide(geo.size)
            let rail = Self.usesRail(geo, wide: wide)
            let stage = showsSensory && !wide ? Self.stageHeight(for: geo.size) : 0
            let cell = wide
                ? wideCellSize(for: geo.size, sensory: showsSensory)
                : cellSize(for: geo.size, withBar: !rail, stage: stage)

            ZStack {
                ZStack {
                    LinearGradient(
                        colors: [Theme.backgroundTop, Theme.backgroundBottom],
                        startPoint: .top,
                        endPoint: .bottom
                    )

                    // Milestone celebration, fading out over the next 200 points.
                    let party = Theme.celebration(model.milestoneTheme)
                    LinearGradient(
                        colors: [party.top, party.bottom],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .opacity(model.celebrationLevel)
                }
                .animation(.easeInOut(duration: 0.7), value: model.celebrationLevel)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                #if !os(tvOS)
                .onTapGesture {
                    // Tapping empty space cancels an armed power-up.
                    model.cancelPower()
                }
                #endif

                if wide {
                    wideLayout(size: geo.size, cell: cell)
                } else {
                    tallLayout(width: geo.size.width, cell: cell, showsBar: !rail, stage: stage)
                }

                if rail {
                    let column = geo.safeAreaInsets.trailing
                    PowerUpRail(model: model, width: min(column - 16, 56))
                        .frame(width: column)
                        .padding(.bottom, 12)
                        // Reaches out of the safe area into the system's trailing column.
                        .padding(.trailing, -column)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                        .allowsHitTesting(!model.isGameOver)
                }

                // The piece being dragged, under the finger or floating above it.
                if let d = drag, let piece = model.tray[d.trayIndex] {
                    PieceView(
                        shape: piece.shape,
                        colorIndex: piece.colorIndex,
                        brickSize: cell - max(2, cell * 0.09),
                        gap: max(2, cell * 0.09)
                    )
                    .position(x: d.location.x, y: d.location.y - DragTargeting.lift(cellSize: cell, floating: floatsPieces, room: roomUnderBoard, toEdge: gameSize.height - d.location.y))
                    .shadow(color: Theme.shadow.opacity(0.35), radius: 8, y: 6)
                    .allowsHitTesting(false)
                }

                if let hint = currentHint {
                    banner(text: hint, tint: model.activePower?.bannerTint ?? Theme.bannerTint, wide: wide, short: rail)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }

                if let toast = model.toast, model.activePower == nil, placing == nil {
                    banner(text: toast, tint: model.toastPower?.bannerTint ?? Theme.bannerTint, wide: wide, short: rail)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }

                if model.isGameOver {
                    GameOverView(model: model)
                        .scaleEffect(scale)
                        .transition(.opacity)
                }
            }
            .coordinateSpace(name: "game")
            .onPreferenceChange(GridFrameKey.self) { gridFrame = $0 }
            .onAppear {
                measure(geo)
                syncSensory(float: true)
            }
            #if os(iOS)
            .onChange(of: settings.sensory) { on in syncSensory(float: on) }
            .onChange(of: settings.sensoryMode) { _ in syncSensory(float: false) }
            .onChange(of: settings.runnerStyle) { _ in syncSensory(float: false) }
            .onChange(of: scenePhase) { phase in SensoryPlayer.shared.setActive(phase == .active) }
            #endif
            .onChange(of: geo.size) { _ in measure(geo) }
            .onReceive(model.$activePower) { power in powerChanged(to: power) }
            #if os(tvOS)
            // Menu finishes a Rotate session; otherwise it does what it always does.
            .onExitCommand(perform: model.activePower == .rotate ? { model.endRotateMode() } : nil)
            #endif
            .sheet(isPresented: $showingSettings) {
                SettingsView(settings: settings, offersFloatPieces: canFloatPieces) { model.newGame() }
                    #if os(iOS)
                    .presentationDetents([.height(settingsHeight)])
                    .presentationDragIndicator(.hidden)
                    #endif
            }
            .alert("Start a new game?", isPresented: $confirmingNewGame) {
                Button("Cancel", role: .cancel) { }
                Button("New Game", role: .destructive) { model.newGame() }
            } message: {
                Text("This board and your score will be lost. Your power-ups are kept.")
            }
            .focusedSceneValue(\.gameActions, gameActions)
        }
    }

    // MARK: - Layout

    /// Space between the board and the side column in the wide layout.
    private static let wideGutter: CGFloat = 40

    /// Landscape iPad, a Mac or Vision Pro window, Apple TV, or anything else wider than
    /// it is tall gets the side-by-side layout; everything else stacks.
    private static func isWide(_ size: CGSize) -> Bool { size.width > size.height }

    /// The iPhone Duo's outer display keeps its clock and camera in a column down the
    /// right side. Where a column like that is there and the stacked layout is short of
    /// height, the power-ups fold into the column instead of a bar along the bottom.
    private static func usesRail(_ geo: GeometryProxy, wide: Bool) -> Bool {
        Platform.input == .drag && !wide
            && geo.safeAreaInsets.trailing >= 50
            && geo.size.height < geo.size.width * 1.7
    }

    private func cellSize(for size: CGSize, withBar: Bool, stage: CGFloat) -> CGFloat {
        let byWidth = (size.width - 30) / CGFloat(GameModel.size)
        // Without the bottom bar, the board gets that height back. The Sensory enhancement
        // stage takes some from the board; the tray shrinks with it and gives back the rest.
        let byHeight = (size.height * (withBar ? 0.47 : 0.53) - stage * 0.36) / CGFloat(GameModel.size)
        return floor(min(byWidth, byHeight))
    }

    /// Whether Sensory enhancement plays under the board. iPhone and iPad only. While it
    /// floats in Picture in Picture the board takes its usual size again.
    private var showsSensory: Bool {
        #if os(iOS)
        return settings.sensory && !sensoryPlayer.isFloating
        #else
        return false
        #endif
    }

    /// The Sensory enhancement stage in the stacked layout: a 16:9 strip along the bottom,
    /// about a fifth of the height.
    private static func stageHeight(for size: CGSize) -> CGFloat {
        floor(min(size.height * 0.2, (size.width - 44) * 9 / 16))
    }

    private func syncSensory(float: Bool) {
        #if os(iOS)
        if settings.sensory {
            SensoryPlayer.shared.play(.init(mode: settings.sensoryMode, style: settings.runnerStyle), float: float)
        } else {
            SensoryPlayer.shared.stop()
        }
        #endif
    }

    @ViewBuilder
    private func sensoryStage(width: CGFloat, height: CGFloat) -> some View {
        #if os(iOS)
        SensoryStage()
            .frame(width: width, height: height)
        #endif
    }

    /// About 60pt per settings row (dark mode, vibrations, float pieces, widget), and the
    /// Sensory enhancement card below them: its switch, then its three choices and the
    /// runner's worlds when it's on.
    private var settingsHeight: CGFloat {
        var height: CGFloat = Haptics.isSupported ? 390 : 330
        if canFloatPieces { height += 60 }
        #if os(iOS)
        height += 80 + (settings.sensory ? 3 * 60 + (settings.sensoryMode == .runner ? 46 : 0) : 0)
        #endif
        return height
    }

    /// The board is 10 cells plus 0.36 cells of padding. Header, score and margins take
    /// about 170pt of the height (scaled up on Apple TV); across, the side column wants
    /// at least 5 cells (room for five power-up chips) plus the gutter and outer margins.
    private func wideCellSize(for size: CGSize, sensory: Bool) -> CGFloat {
        let board = CGFloat(GameModel.size) + 0.36
        let byHeight = (size.height - 170 * scale) / board
        let byWidth = (size.width - Self.wideGutter - 44) / (board + 5)
        // The Sensory enhancement stage goes in the side column, which needs the board a
        // size smaller.
        return max(1, floor(min(byHeight, byWidth) * (sensory ? 0.86 : 1)))
    }

    /// Whatever width the board leaves, capped so the tray doesn't sprawl.
    private func sideColumnWidth(for size: CGSize, cell: CGFloat) -> CGFloat {
        let boardWidth = cell * CGFloat(GameModel.size) + BoardView.padding(cellSize: cell) * 2
        return max(0, min(size.width - boardWidth - Self.wideGutter - 44, cell * 5.5))
    }

    /// Phones and narrow windows: header, score and board, then the tray and power-ups.
    private func tallLayout(width: CGFloat, cell: CGFloat, showsBar: Bool, stage: CGFloat) -> some View {
        VStack(spacing: 0) {
            header
                .padding(.horizontal, 22)
                .padding(.top, 4)

            Spacer(minLength: 6)

            boardBlock(cell: cell)
                // Nudges the block 12pt down. The three flexible spacers each give
                // back a third of any padding added here, so the value is 18.
                .padding(.top, 18)

            Spacer(minLength: 6)

            tray(cell: cell, slotWidth: width / 3, vertical: false)

            Spacer(minLength: 4)

            if showsBar {
                powerUps
                    .padding(.horizontal, 18)
                    .padding(.bottom, 6)
            }

            if stage > 0 {
                sensoryStage(width: stage * 16 / 9, height: stage)
                    .padding(.top, 4)
                    .padding(.bottom, 6)
            }
        }
    }

    /// Wide spaces: the header across the top, the board on the left, and the tray
    /// stacked in a column beside it with the power-ups underneath.
    private func wideLayout(size: CGSize, cell: CGFloat) -> some View {
        let side = sideColumnWidth(for: size, cell: cell)

        return VStack(spacing: 0) {
            header
                .padding(.horizontal, 22)
                .padding(.top, 4)

            Spacer(minLength: 6)

            HStack(alignment: .center, spacing: Self.wideGutter) {
                boardBlock(cell: cell)

                VStack(spacing: 14 * scale) {
                    tray(cell: cell, slotWidth: side, vertical: true)

                    powerUps
                        .frame(width: side)

                    if showsSensory {
                        sensoryStage(width: side, height: side * 9 / 16)
                    }
                }
            }

            Spacer(minLength: 6)
        }
    }

    /// The score centred over the board, with the version stamped under its corner.
    private func boardBlock(cell: CGFloat) -> some View {
        VStack(spacing: 8) {
            scoreBoard

            VStack(alignment: .leading, spacing: 3) {
                board(cell: cell)

                Text(Self.versionLabel)
                    .font(.system(size: 8, weight: .medium, design: .rounded))
                    .foregroundColor(Theme.versionInk)
                    .padding(.leading, 6)
            }
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    @ViewBuilder
    private func board(cell: CGFloat) -> some View {
        let view = BoardView(model: model, cellSize: cell, ghost: ghost(cellSize: cell), aim: aim)

        if usesRemote {
            // The remote presses the board to drop what it is moving; arrows move it.
            Button(action: pressBoard) { view }
                .buttonStyle(FocusLiftStyle(focusedScale: 1))
                .focused($boardFocused)
                .disabled(placing == nil)
                .accessibilityIdentifier("board")
                .accessibilityLabel("Board")
                .accessibilityValue(aimDescription)
                #if os(tvOS)
                .onMoveCommand(perform: moveCursor)
                .onExitCommand(perform: cancelPlacing)
                #endif
        } else {
            view
                .allowsHitTesting(!model.isGameOver)
                .accessibilityIdentifier("board")
        }
    }

    private func tray(cell: CGFloat, slotWidth: CGFloat, vertical: Bool) -> some View {
        TrayView(
            model: model,
            cellSize: cell,
            slotWidth: slotWidth,
            vertical: vertical,
            draggingIndex: drag?.trayIndex,
            onDragChanged: { index, location in
                drag = DragInfo(trayIndex: index, location: location)
            },
            onDragEnded: { index in
                commitDrag(index: index, cellSize: cell)
            },
            selectedIndex: placing?.trayIndex,
            onSelect: usesRemote ? { pick(trayIndex: $0) } : nil
        )
        .allowsHitTesting(!model.isGameOver)
        .disabled(controlsLocked)
    }

    private var powerUps: some View {
        PowerUpBar(model: model)
            .allowsHitTesting(!model.isGameOver)
            .disabled(controlsLocked)
    }

    /// Marketing version and build, e.g. "v1.0 (1)".
    static let versionLabel: String = {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "1.0"
        let build = info?["CFBundleVersion"] as? String ?? "1"
        return "v\(version) (\(build))"
    }()

    // MARK: - Header

    private var header: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: -2 * scale) {
                Text("BRICKS!")
                    .font(.system(size: 34 * scale, weight: .black, design: .rounded))
                    .foregroundStyle(Theme.logoGradient)
                Text("best \(model.best)")
                    .font(.system(size: 13 * scale, weight: .semibold, design: .rounded))
                    .foregroundColor(Theme.inkSoft)
            }

            Spacer()

            if gameCenter.isSignedIn {
                Button {
                    Haptics.tap()
                    gameCenter.show(.dashboard)
                } label: {
                    Image(systemName: "trophy.fill")
                        .font(.system(size: 18 * scale, weight: .semibold))
                        .foregroundColor(Theme.inkSoft)
                        .frame(width: 42 * scale, height: 42 * scale)
                        .background(Circle().fill(Theme.chip))
                }
                .buttonStyle(FocusLiftStyle())
                .disabled(controlsLocked)
                .accessibilityLabel("Game Center")
                .padding(.trailing, 6 * scale)
            }

            Button {
                Haptics.tap()
                showingSettings = true
            } label: {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 19 * scale, weight: .semibold))
                    .foregroundColor(Theme.inkSoft)
                    .frame(width: 42 * scale, height: 42 * scale)
                    .background(Circle().fill(Theme.chip))
            }
            .buttonStyle(FocusLiftStyle())
            .disabled(controlsLocked)
            .accessibilityLabel("Settings")
        }
    }

    /// The running score, centred directly above the board, with the combo streak
    /// sitting off to its right. The badge is laid over the row rather than beside the
    /// score so that the score itself stays put when a streak starts.
    private var scoreBoard: some View {
        ZStack {
            Text("\(model.score)")
                .font(.system(size: 42 * scale, weight: .heavy, design: .rounded))
                .foregroundColor(Theme.ink)
                .contentTransition(.numericText())
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("score")

            if model.combo >= 2 {
                HStack {
                    Spacer()
                    comboBadge
                }
                .padding(.trailing, 14 * scale)
                .transition(.scale(scale: 0.5).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.35, dampingFraction: 0.6), value: model.combo)
    }

    /// One clear is not a combo; the badge appears on the second in a row. Every fifth
    /// one turns the board rainbow, and the badge wears the same rainbow to say so.
    private var comboBadge: some View {
        let rainbow = model.comboFlared

        return HStack(spacing: 4 * scale) {
            Image(systemName: "flame.fill")
                .font(.system(size: 11 * scale, weight: .black))
            Text("Combo \(model.combo)")
                .font(.system(size: 13 * scale, weight: .heavy, design: .rounded))
                .contentTransition(.numericText())
        }
        .foregroundColor(.white)
        .padding(.horizontal, 10 * scale)
        .padding(.vertical, 6 * scale)
        .background(
            Capsule().fill(
                LinearGradient(
                    // The fifth combo flares in whatever the board is about to wear, so
                    // the badge and the bricks never disagree about what just happened.
                    colors: rainbow
                        ? (0..<5).map {
                            Theme.block(Theme.festive
                                ? Theme.festiveIndex(row: 0, col: $0)
                                : Theme.rainbowIndex(row: 0, col: $0 * 2))
                        }
                        : [Theme.gift, Theme.gift],
                    startPoint: .leading,
                    endPoint: .trailing
                )
            )
        )
        .shadow(color: Theme.gift.opacity(0.4), radius: 5 * scale, y: 2)
        .scaleEffect(rainbow ? 1.1 : 1)
        // A new badge per step, so each one pops in rather than quietly renumbering.
        .id(model.combo)
    }

    /// A message capsule, in the same filled look the combo badge wears: white type on
    /// the tint rather than outlined in it, since anything to do with a power-up is
    /// filled in that power-up's own colour and the pastels are too light to carry it.
    ///
    /// Phones show it in the gap between the header and the score; wide layouts have no
    /// such gap, so it sits in the header row's empty middle instead. A short screen
    /// (the Duo's outer display) has neither, so it goes over the tray.
    private func banner(text: String, tint: Color, wide: Bool, short: Bool) -> some View {
        VStack {
            if short { Spacer() }
            Text(text)
                .font(.system(size: 14 * scale, weight: .heavy, design: .rounded))
                .foregroundColor(.white)
                .padding(.horizontal, 16 * scale)
                .padding(.vertical, 9 * scale)
                .background(
                    Capsule().fill(tint)
                        .shadow(color: tint.opacity(0.45), radius: 8, y: 3)
                )
                .padding(.top, short ? 0 : (wide ? 14 : 78) * scale)
                .padding(.bottom, short ? 40 : 0)
            if !short { Spacer() }
        }
        .allowsHitTesting(false)
    }

    /// What the banner says: an armed power-up's instructions, or how to place a piece
    /// with the remote.
    private var currentHint: String? {
        // The bomb's hint changes once it is aimed, so the model decides which step the
        // armed power-up is on rather than the view reading `targetHint` directly.
        if model.activePower != nil, let hint = model.powerHint { return hint }
        if placing?.trayIndex != nil { return String(localized: "Move it with the remote, then press to place") }
        return nil
    }

    // MARK: - Drag targeting

    private func measure(_ geo: GeometryProxy) {
        gameSize = geo.size
    }

    /// Whether "Float pieces" is on offer: wherever pieces are dragged (iPhone, iPad, Mac,
    /// Vision Pro). The lift adapts to the room under the board, so any layout works.
    private var canFloatPieces: Bool { Platform.input == .drag }

    /// The space between the board and the bottom of the game, which decides how far a
    /// floating piece can stay lifted near the edge (`DragTargeting.lift`).
    private var roomUnderBoard: CGFloat { max(0, gameSize.height - gridFrame.maxY) }

    /// The setting only applies where it's on offer.
    private var floatsPieces: Bool { settings.floatPieces && canFloatPieces }

    /// Top-left board coordinate the dragged piece currently sits on.
    private func dragTarget(cellSize: CGFloat) -> (row: Int, col: Int)? {
        guard let d = drag, let piece = model.tray[d.trayIndex], gridFrame != .zero else { return nil }

        return DragTargeting.target(
            finger: d.location,
            shapeRows: piece.shape.rows,
            shapeCols: piece.shape.cols,
            gridOrigin: gridFrame.origin,
            cellSize: cellSize,
            floating: floatsPieces,
            room: roomUnderBoard,
            edge: gameSize.height
        )
    }

    private func ghost(cellSize: CGFloat) -> Ghost? {
        if let p = placing, let index = p.trayIndex, let piece = model.tray[index] {
            return Ghost.preview(of: piece, atRow: p.cursor.row, col: p.cursor.col, on: model)
        }
        guard let d = drag, let piece = model.tray[d.trayIndex], let t = dragTarget(cellSize: cellSize)
        else { return nil }
        return Ghost.preview(of: piece, atRow: t.row, col: t.col, on: model)
    }

    private func commitDrag(index: Int, cellSize: CGFloat) {
        defer { drag = nil }
        guard let t = dragTarget(cellSize: cellSize) else { return }
        model.place(trayIndex: index, atRow: t.row, col: t.col)
    }

    // MARK: - Remote (Apple TV)

    /// The cells outlined while the remote is aiming.
    private var aim: Aim? {
        guard let p = placing else { return nil }
        let c = p.cursor

        if let index = p.trayIndex, let piece = model.tray[index] {
            let cells = Set(piece.shape.points.map { GridPoint(r: c.row + $0.r, c: c.col + $0.c) })
            return Aim(cells: cells, blocked: !model.canPlace(piece.shape, atRow: c.row, col: c.col))
        }

        // A hammer hits one cell; a bomb hits the 3x3 around it.
        let reach = model.activePower == .bomb ? 1 : 0
        var cells = Set<GridPoint>()
        for r in (c.row - reach)...(c.row + reach) where (0..<GameModel.size).contains(r) {
            for col in (c.col - reach)...(c.col + reach) where (0..<GameModel.size).contains(col) {
                cells.insert(GridPoint(r: r, c: col))
            }
        }
        return Aim(cells: cells)
    }

    /// Where the remote is aiming, for VoiceOver (and the UI tests).
    private var aimDescription: String {
        guard let p = placing else { return "" }
        let spot = String(localized: "row \(p.cursor.row + 1), column \(p.cursor.col + 1)")
        return aim?.blocked == true ? String(localized: "\(spot), doesn't fit") : spot
    }

    /// Picks a tray piece up and puts it on the board where it fits nearest the middle.
    private func pick(trayIndex index: Int) {
        guard let piece = model.tray[index] else { return }
        var cursor = PlacementCursor(rows: piece.shape.rows, cols: piece.shape.cols, boardSize: GameModel.size)
        if let spot = nearestFit(for: piece.shape, to: cursor) {
            cursor.move(rows: spot.row - cursor.row, cols: spot.col - cursor.col)
        }
        Haptics.tap()
        placing = Placing(trayIndex: index, cursor: cursor)
        boardFocused = true
    }

    /// The legal spot closest to the cursor's starting point, so a press usually works
    /// straight away.
    private func nearestFit(for shape: Shape, to cursor: PlacementCursor) -> (row: Int, col: Int)? {
        let last = GameModel.size
        var best: (row: Int, col: Int, distance: Int)? = nil
        for r in 0...(last - shape.rows) {
            for c in 0...(last - shape.cols) where model.canPlace(shape, atRow: r, col: c) {
                let d = abs(r - cursor.row) + abs(c - cursor.col)
                if best == nil || d < best!.distance { best = (r, c, d) }
            }
        }
        return best.map { ($0.row, $0.col) }
    }

    /// Hammer and bomb need a target, so arming one hands the remote to the board.
    private func powerChanged(to power: PowerUp?) {
        guard usesRemote else { return }
        if power == .hammer || power == .bomb {
            placing = Placing(
                trayIndex: nil,
                cursor: PlacementCursor(rows: 1, cols: 1, boardSize: GameModel.size)
            )
            boardFocused = true
        } else if placing?.trayIndex == nil {
            placing = nil
        }
    }

    #if os(tvOS)
    private func moveCursor(_ direction: MoveCommandDirection) {
        guard var p = placing else { return }
        switch direction {
        case .up: p.cursor.move(rows: -1, cols: 0)
        case .down: p.cursor.move(rows: 1, cols: 0)
        case .left: p.cursor.move(rows: 0, cols: -1)
        case .right: p.cursor.move(rows: 0, cols: 1)
        @unknown default: return
        }
        placing = p
    }
    #endif

    private func pressBoard() {
        guard let p = placing else { return }
        if let index = p.trayIndex {
            guard model.place(trayIndex: index, atRow: p.cursor.row, col: p.cursor.col) else { return }
        } else {
            model.applyTargetedPower(atRow: p.cursor.row, col: p.cursor.col)
        }
        placing = nil
        boardFocused = false
    }

    private func cancelPlacing() {
        if placing?.trayIndex == nil { model.cancelPower() }
        placing = nil
        boardFocused = false
    }

    // MARK: - Menu commands (Mac, iPad keyboard, Vision Pro)

    private var gameActions: GameActions {
        GameActions(
            newGame: { confirmingNewGame = true },
            undo: { model.tapPowerUp(.undo) },
            canUndo: model.count(of: .undo) > 0 && !model.isGameOver,
            showSettings: { showingSettings = true }
        )
    }
}

/// What the app's menu commands can do to the game in the focused window.
struct GameActions {
    let newGame: () -> Void
    let undo: () -> Void
    let canUndo: Bool
    let showSettings: () -> Void
}

private struct GameActionsKey: FocusedValueKey {
    typealias Value = GameActions
}

extension FocusedValues {
    var gameActions: GameActions? {
        get { self[GameActionsKey.self] }
        set { self[GameActionsKey.self] = newValue }
    }
}
