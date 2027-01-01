import SwiftUI

/// The BRICKS! wordmark over the game. It wears the score's colour until it's touched:
/// wherever a finger or pointer goes, the pink-to-blue gradient shows through, holds for
/// two seconds after the touch lifts, then fades back. Dragging across lights the lot.
struct LogoView: View {
    let size: CGFloat

    /// One touch, from landing to lifting. Each fades on its own clock, so a second tap
    /// neither hurries nor holds up the first.
    private struct Trail: Identifiable {
        let id = UUID()
        var points: [CGPoint]
        var lit = true
    }

    /// How long a trail stays once the finger is off it, and how long it takes to go.
    private static let hold: TimeInterval = 2
    private static let fade: TimeInterval = 0.8

    @State private var trails: [Trail] = []
    @State private var current: UUID? = nil
    /// Resets itself however the touch ends, including one the system takes away, which
    /// never reaches `onEnded`.
    @GestureState private var touching = false

    var body: some View {
        word
            .foregroundColor(.clear)
            .overlay {
                ZStack {
                    Theme.ink
                    Theme.logoGradient.mask { touched }
                }
                .mask { word }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text("BRICKS!"))
            .accessibilityAddTraits(.isStaticText)
            .accessibilityIdentifier("logo")
            // A little slack round the letters, which are thin for a fingertip.
            .contentShape(Rectangle().inset(by: -6))
            #if !os(tvOS)
            .gesture(touch)
            .onChange(of: touching) { if !$0 { lift() } }
            #endif
            // Touches arrive in raw coordinates, so the word must not mirror under them.
            .environment(\.layoutDirection, .leftToRight)
    }

    private var word: some View {
        Text("BRICKS!")
            .font(.system(size: size, weight: .black, design: .rounded))
            .lineLimit(1)
    }

    /// Everywhere that has been touched lately, a fingertip wide with soft edges.
    private var touched: some View {
        ZStack {
            ForEach(trails) { trail in
                Path { path in
                    path.addLines(trail.points)
                    // A tap is a line of no length, which still draws its round cap.
                    if let only = trail.points.first, trail.points.count == 1 { path.addLine(to: only) }
                }
                .stroke(Color.black, style: StrokeStyle(lineWidth: size, lineCap: .round, lineJoin: .round))
                .blur(radius: size * 0.1)
                .opacity(trail.lit ? 1 : 0)
            }
        }
    }

    #if !os(tvOS)
    private var touch: some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($touching) { _, state, _ in state = true }
            .onChanged { value in
                if let i = trails.firstIndex(where: { $0.id == current }) {
                    trails[i].points.append(value.location)
                } else {
                    let trail = Trail(points: [value.location])
                    current = trail.id
                    trails.append(trail)
                }
            }
    }

    private func lift() {
        guard let id = current else { return }
        current = nil
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: UInt64(Self.hold * 1e9))
            withAnimation(.easeInOut(duration: Self.fade)) {
                if let i = trails.firstIndex(where: { $0.id == id }) { trails[i].lit = false }
            }
            try? await Task.sleep(nanoseconds: UInt64(Self.fade * 1e9))
            trails.removeAll { $0.id == id }
        }
    }
    #endif
}
