import SwiftUI
#if canImport(AppKit) && !targetEnvironment(macCatalyst)
import AppKit
#endif

extension Color {
    init(hex: UInt32) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: 1
        )
    }

    /// The same colour with every channel scaled down. The pastel tints are far too
    /// light to carry white text, so a surface filled with one uses a deeper version.
    init(hex: UInt32, deepened: Double) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255 * deepened,
            green: Double((hex >> 8) & 0xFF) / 255 * deepened,
            blue: Double(hex & 0xFF) / 255 * deepened,
            opacity: 1
        )
    }

    /// A colour that resolves differently in light and dark mode. The scheme comes from
    /// the view's trait collection, which the root view drives from the user's setting,
    /// so every surface flips without any call site knowing about it.
    static func adaptive(_ light: UInt32, _ dark: UInt32) -> Color {
        #if os(watchOS)
        // Apple Watch is always dark.
        return Color(hex: dark)
        #elseif canImport(UIKit)
        return Color(UIColor { traits in
            UIColor(hex: traits.userInterfaceStyle == .dark ? dark : light)
        })
        #elseif canImport(AppKit)
        // On the Mac the window's appearance plays the trait collection's part.
        return Color(NSColor(name: nil) { appearance in
            let isDark = appearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
            return NSColor(hex: isDark ? dark : light)
        })
        #else
        return Color(hex: light)
        #endif
    }
}

#if canImport(AppKit) && !targetEnvironment(macCatalyst)
extension NSColor {
    convenience init(hex: UInt32) {
        self.init(
            srgbRed: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}
#endif

#if canImport(UIKit) && !os(watchOS)
extension UIColor {
    convenience init(hex: UInt32) {
        self.init(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}
#endif

/// Pastel palette for BRICKS!
enum Theme {

    // Nine pastel block colours — one per piece family.
    static let blocks: [Color] = [
        Color(hex: 0xFFA8C5), // blush
        Color(hex: 0xFFB59E), // coral
        Color(hex: 0xFFCF9E), // apricot
        Color(hex: 0xF3DE84), // butter
        Color(hex: 0xA8E6B8), // mint
        Color(hex: 0x8FDDE7), // aqua
        Color(hex: 0xA6BDF7), // cornflower
        Color(hex: 0xC8AEF0), // lilac
        Color(hex: 0x7FCDCD), // teal
        // Festive pair, from `yearRoundCount` on. Deeper than the pastels above so they
        // read as red and green rather than blush and mint, but the same soft family.
        // No piece is ever dealt in these: only a Christmas repaint puts them on the board.
        Color(hex: 0xEE7E86), // holly
        Color(hex: 0x72C089)  // pine
    ]

    /// Slightly deeper version of each block colour, used for the bottom bevel.
    static let blockShades: [Color] = [
        Color(hex: 0xE98BA9),
        Color(hex: 0xE99A82),
        Color(hex: 0xE9B482),
        Color(hex: 0xDCC46A),
        Color(hex: 0x8DCB9D),
        Color(hex: 0x74C2CC),
        Color(hex: 0x8BA2DC),
        Color(hex: 0xAD93D5),
        Color(hex: 0x63B0B0),
        Color(hex: 0xD4656E),
        Color(hex: 0x59A670)
    ]

    /// The screen behind everything. Christmas warms the head to blush and cools the foot
    /// to pine, kept faint: the board, the tray and the power-up chips all sit on this and
    /// have to stay readable, so it's a wash rather than a colour.
    static var backgroundTop: Color {
        festive ? Color.adaptive(0xFCF1EF, 0x2B1D22) : Color.adaptive(0xFDF7F2, 0x241F2E)
    }

    static var backgroundBottom: Color {
        festive ? Color.adaptive(0xE6F0E7, 0x15201A) : Color.adaptive(0xF0E8F4, 0x191622)
    }

    /// Backgrounds shown for 200 points after each 1000-point milestone.
    /// One is picked at random each time, never the same one twice running.
    struct Celebration {
        let name: String
        let top: Color
        let bottom: Color
    }

    /// Every celebration fades to the same near-white foot, which keeps the tray
    /// readable whatever colour is running at the top.
    static let celebrationFoot = Color.adaptive(0xFCFCFB, 0x191622)

    static let celebrations: [Celebration] = [
        Celebration(name: "blush",  top: Color(hex: 0xFFA3C6), bottom: celebrationFoot),
        Celebration(name: "coral",  top: Color(hex: 0xFFB098), bottom: celebrationFoot),
        Celebration(name: "teal",   top: Color(hex: 0xA0E2E1), bottom: celebrationFoot),
        Celebration(name: "aqua",   top: Color(hex: 0x73DFE8), bottom: celebrationFoot),
        Celebration(name: "mint",   top: Color(hex: 0x95E8B4), bottom: celebrationFoot),
        Celebration(name: "yellow", top: Color(hex: 0xF8DC74), bottom: celebrationFoot),
        Celebration(name: "lilac",  top: Color(hex: 0xCCACF5), bottom: celebrationFoot)
    ]

    static func celebration(_ index: Int?) -> Celebration {
        celebrations[(index ?? 0) % celebrations.count]
    }

    static let boardBackground = Color.adaptive(0xF6EDE6, 0x2E2839)
    static let emptyCell = Color.adaptive(0xE7DCD3, 0x3B3449)
    static let emptyCellHighlight = Color.adaptive(0xD6C8BD, 0x4C4360)

    static let ink = Color.adaptive(0x5C5059, 0xF2EDF5)
    static let inkSoft = Color.adaptive(0x9A8D95, 0xA79DB3)

    static let gift = Color.adaptive(0xFF7FA6, 0xFF8FB2)
    static let giftGlow = Color.adaptive(0xFFD4E2, 0x5A2F42)

    /// The gift square's own two colours, which Christmas moves to holly on pine while
    /// `gift` itself stays put — that one is the app's accent, worn by the combo pill, the
    /// banners, the How-to-play dots and the power-up badges, and dragging all of those
    /// into the theme would dress the whole app rather than the board.
    static var giftMark: Color { festive ? Color.adaptive(0xC9565F, 0xEE7E86) : gift }

    static var giftMarkGlow: Color { festive ? Color.adaptive(0xDCEDDD, 0x263A2C) : giftGlow }

    /// Outline of the cells being aimed at by remote or by tap; red when the piece won't fit.
    static let aim = Color.adaptive(0x5C5059, 0xF2EDF5)
    static let aimBlocked = Color(hex: 0xE8555F)

    /// Very light brown, for the version stamp under the board.
    static let versionInk = Color.adaptive(0xCBBAAE, 0x5B5170)

    static let trayWell = Color.adaptive(0xF6EDE6, 0x2E2839)
    static let chip = Color.adaptive(0xFFFFFF, 0x332C40)
    static let chipActive = Color.adaptive(0xFFE6EF, 0x45374F)
    /// Raised surfaces: the game-over card, the settings sheet, the toast capsule.
    static let card = Color.adaptive(0xFFFFFF, 0x2A2436)
    static let chipBorder = Color.adaptive(0xE6DAD1, 0x453D54)
    static let shadow = Color.adaptive(0xC9B8AC, 0x000000)

    /// Palette slot for each of the nine piece families, ordered so that pieces which
    /// are easy to confuse by silhouette — the bars especially — land on clearly
    /// different hues rather than neighbouring ones.
    private static let familyPalette = [8, 5, 3, 6, 1, 4, 7, 2, 0]

    static func familyColor(_ family: Int) -> Int {
        familyPalette[family % familyPalette.count]
    }

    /// The nine pastels in hue order, for the rainbow the board puts on after a
    /// five-line clear. Banding it on `row + col` draws diagonal stripes.
    private static let rainbowOrder = [1, 2, 3, 4, 8, 5, 6, 7, 0]

    static func rainbowIndex(row: Int, col: Int) -> Int {
        rainbowOrder[(row + col) % rainbowOrder.count]
    }

    /// A block colour for the whole board to take over after a multi-line clear.
    /// `avoiding` is the colour it is already wearing, so the change always shows.
    /// Drawn from the year-round nine, never the festive pair.
    static func randomBlock(avoiding current: Int?) -> Int {
        (0..<yearRoundCount).filter { $0 != current }.randomElement() ?? 0
    }

    // MARK: - Christmas

    /// How many of `blocks` are the year-round palette. Pieces are dealt from these and
    /// a classic repaint picks from these; the festive colours sit after them.
    static let yearRoundCount = 9

    /// Whether the Christmas theme is on. On by default, and `Settings` keeps it in step
    /// with the player's choice — a static, like `Haptics.enabled` and `Sound.enabled`,
    /// so `GameModel` can read it without owning a reference to `Settings`.
    ///
    /// It starts from the App Group rather than from `true` for the widget's sake: the
    /// extension draws the same background and gift marks but never builds a `Settings`,
    /// so the shared value is the only thing it has to go on. In the app this is
    /// overwritten at launch by `Settings.init`, which reads the same place.
    static var festive = WidgetSnapshot.isFestive

    /// Holly and pine, alternating on `row + col` so the board reads as candy-cane
    /// diagonals — the same banding trick as `rainbowIndex`, with two colours instead
    /// of nine.
    static func festiveIndex(row: Int, col: Int) -> Int {
        yearRoundCount + (row + col) % 2
    }

    /// True for a colour only a Christmas repaint produces. Switching the theme off uses
    /// this to find the bricks that have to change back.
    static func isFestive(_ index: Int) -> Bool { index >= yearRoundCount }

    /// Holly and pine taken deep enough to carry white text, for a banner filled with one
    /// rather than outlined in it. `index` picks between them, so a given power-up always
    /// wears the same colour and neighbours differ — the board's banding, on a capsule.
    static func festiveBanner(_ index: Int) -> Color {
        index % 2 == 0 ? Color(hex: 0xC9565F) : Color(hex: 0x3E8E5E)
    }

    /// What a banner wears when it has no power-up to take a colour from.
    static var bannerTint: Color { festive ? festiveBanner(0) : gift }

    /// The wordmark, in the three places it is drawn.
    static var logoColors: [Color] {
        festive
            ? [Color(hex: 0xE2606B), Color(hex: 0x4FA86B)]
            : [Color(hex: 0xF08FB4), Color(hex: 0xA6BDF7)]
    }

    /// The filled buttons that carry white text — "Play again" and "Update". Christmas
    /// hands them the deepened holly and pine the banners already wear, since the pastel
    /// pair would not hold white at this size.
    static var buttonColors: [Color] {
        festive
            ? [festiveBanner(0), festiveBanner(1)]
            : [Color(hex: 0xF08FB4), Color(hex: 0xB39BF0)]
    }

    static var logoGradient: LinearGradient { run(logoColors) }
    static var buttonGradient: LinearGradient { run(buttonColors) }

    /// Left to right through two colours.
    ///
    /// Red sits opposite green on the wheel, so any blend between them averages to a
    /// muddy brown at the halfway mark — there is no pair of a festive red and a festive
    /// green that doesn't. Christmas therefore holds each colour flat across its own half
    /// and trades them over a narrow band, so the brown is a seam rather than a stretch:
    /// about half a letter in the wordmark, and a finger's width on a button, where a
    /// wide fill would otherwise show it as a smear. The pastel pair are neighbours on
    /// the wheel and blend clean, so they run the whole way.
    private static let festiveSeam: (CGFloat, CGFloat) = (0.47, 0.53)

    private static func run(_ colors: [Color]) -> LinearGradient {
        let stops: [Gradient.Stop] = festive
            ? [.init(color: colors[0], location: 0), .init(color: colors[0], location: festiveSeam.0),
               .init(color: colors[1], location: festiveSeam.1), .init(color: colors[1], location: 1)]
            : [.init(color: colors[0], location: 0), .init(color: colors[1], location: 1)]
        return LinearGradient(stops: stops, startPoint: .leading, endPoint: .trailing)
    }

    static func block(_ index: Int) -> Color { blocks[index % blocks.count] }
    static func shade(_ index: Int) -> Color { blockShades[index % blockShades.count] }
}

/// A single rounded pastel brick, used on the board, in the tray and while dragging.
struct BrickView: View {
    let colorIndex: Int
    let size: CGFloat
    var giftMovesLeft: Int? = nil

    private var corner: CGFloat { max(3, size * 0.22) }

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Theme.shade(colorIndex))

            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [Theme.block(colorIndex).opacity(0.98), Theme.block(colorIndex)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
                .padding(.bottom, max(1, size * 0.09))

            RoundedRectangle(cornerRadius: corner * 0.8, style: .continuous)
                .fill(Color.white.opacity(0.35))
                .padding(.horizontal, size * 0.16)
                .padding(.top, size * 0.13)
                .frame(height: size * 0.2)
                .frame(maxHeight: .infinity, alignment: .top)

            if let movesLeft = giftMovesLeft {
                GiftMark(movesLeft: movesLeft, size: size, onBrick: true)
            }
        }
        .frame(width: size, height: size)
    }
}

/// The gift marker: a wrapped-gift glyph with the moves it has left before expiring.
/// Shown both on an open square and on top of the brick that covers it.
struct GiftMark: View {
    let movesLeft: Int
    let size: CGFloat
    var onBrick: Bool = false

    /// Runs hot as the gift is about to expire.
    private var urgent: Bool { movesLeft <= 3 }

    var body: some View {
        ZStack {
            if !onBrick {
                Circle()
                    .fill(urgent ? Color(hex: 0xFFD0D0) : Theme.giftMarkGlow)
                    .frame(width: size * 0.95, height: size * 0.95)
            }

            Image(systemName: "gift.fill")
                .font(.system(size: size * (onBrick ? 0.44 : 0.5), weight: .bold))
                .foregroundColor(onBrick ? .white : (urgent ? Color(hex: 0xE8555F) : Theme.giftMark))
                .shadow(color: onBrick ? Theme.giftMark.opacity(0.9) : .clear, radius: size * 0.1)
                .offset(y: -size * 0.09)

            Text("\(movesLeft)")
                .font(.system(size: size * 0.34, weight: .black, design: .rounded))
                .foregroundColor(.white)
                .padding(.horizontal, size * 0.09)
                .background(
                    Capsule().fill(urgent ? Color(hex: 0xE8555F) : Theme.giftMark)
                )
                .offset(y: size * 0.28)
        }
        .frame(width: size, height: size)
    }
}
