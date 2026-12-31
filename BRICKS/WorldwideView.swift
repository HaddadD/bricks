import SwiftUI

/// The Worldwide board: this week's and all-time top 100 from every device. Everyone
/// signed in to Game Center is on it under their Game Center name; there's nothing to join.
struct WorldwideView: View {
    @ObservedObject var worldwide = Worldwide.shared
    @Environment(\.dismiss) private var dismiss

    @State private var board: Worldwide.Board = .weekly
    @State private var loaded = false

    private var scale: CGFloat { Platform.uiScale }

    var body: some View {
        ZStack {
            LinearGradient(colors: [Theme.backgroundTop, Theme.backgroundBottom], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()

            // Keep controls inside the safe area, including the Duo's outer display.
            VStack(spacing: 0) {
                header
                    .padding(.horizontal, compact ? 4 : 16)
                    .padding(.vertical, compact ? 0 : 8)

                ScrollView {
                    VStack(spacing: 14) {
                        you
                        picker
                        list
                    }
                    .padding(.horizontal, compact ? 4 : 20)
                    .padding(.bottom, compact ? 4 : 18)
                    #if os(tvOS)
                    .frame(maxWidth: 900)
                    #endif
                }
            }
        }
        #if os(macOS) || os(visionOS)
        .frame(width: 440, height: 620)
        #endif
        .task {
            await worldwide.sendPending()
            await worldwide.load()
            loaded = true
        }
    }

    private var compact: Bool {
        #if os(watchOS)
        return true
        #else
        return false
        #endif
    }

    // MARK: - Parts

    private var header: some View {
        let target: CGFloat = compact ? 34 : 44 * scale
        return HStack(spacing: 4) {
            Button { dismiss() } label: {
                Image(systemName: "xmark")
                    .font(.system(size: (compact ? 13 : 16) * scale, weight: .bold))
                    .foregroundColor(Theme.ink)
                    .frame(width: target, height: target)
                    .background(Circle().fill(Theme.card))
                    .contentShape(Rectangle())
            }
            #if !os(tvOS)
            .buttonStyle(.plain)
            #endif
            #if os(macOS) || os(iOS) || os(visionOS)
            .keyboardShortcut(.cancelAction)
            #endif
            .accessibilityLabel("Done")
            .accessibilityIdentifier("worldwide-close")

            Text("Worldwide")
                .font(.system(size: compact ? 17 : 22, weight: .black, design: .rounded))
                .foregroundColor(Theme.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.65)
                .frame(maxWidth: .infinity)
            Color.clear.frame(width: target, height: 1)
        }
    }

    /// Who you are and where you stand, or how to get on the board.
    @ViewBuilder
    private var you: some View {
        VStack(spacing: 8) {
            if worldwide.status == .signedIn, let nickname = worldwide.nickname {
                Text("Playing as \(nickname)")
                    .font(.system(size: 15, weight: .bold, design: .rounded))
                    .foregroundColor(Theme.ink)
                    .multilineTextAlignment(.center)
                if let me = worldwide.mine[board] {
                    Text("You: #\(me.rank)")
                        .font(.system(size: 13, weight: .semibold, design: .rounded))
                        .foregroundColor(Theme.inkSoft)
                }
                note("Your Game Center name and best scores appear on this board.")
            } else {
                Text("One board for everyone who plays BRICKS!, on Apple devices and Android.")
                    .font(.system(size: 14, weight: .semibold, design: .rounded))
                    .foregroundColor(Theme.ink)
                    .multilineTextAlignment(.center)
                switch worldwide.status {
                case .signedOut: note("Sign in to Game Center to put your scores on this board.")
                case .unavailable: note("Couldn't reach the Worldwide board. Check your connection and try again.")
                default: note("Loading…")
                }
            }
        }
        .padding(compact ? 8 : 16)
        .frame(maxWidth: .infinity)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Theme.card))
    }

    private func note(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.system(size: 12, weight: .medium, design: .rounded))
            .foregroundColor(Theme.inkSoft)
            .multilineTextAlignment(.center)
    }

    private var picker: some View {
        HStack(spacing: 6) {
            tab("This week", .weekly)
            tab("All time", .alltime)
        }
    }

    @ViewBuilder
    private var list: some View {
        let entries = worldwide.boards[board] ?? []
        if entries.isEmpty {
            Text(!loaded ? "Loading…" : worldwide.loadFailed
                 ? "Couldn't reach the Worldwide board. Check your connection and try again."
                 : board == .weekly ? "No scores yet this week." : "No scores yet.")
                .font(.system(size: 13, weight: .medium, design: .rounded))
                .foregroundColor(Theme.inkSoft)
                .multilineTextAlignment(.center)
                .padding(.vertical, 24)
        } else {
            LazyVStack(spacing: 4) {
                // By position: nicknames aren't unique, so two rows can look the same.
                ForEach(Array(entries.enumerated()), id: \.offset) { _, entry in row(entry) }
            }
        }
    }

    private func row(_ entry: Worldwide.Entry) -> some View {
        let isMe = entry.you == true || (worldwide.mine[board].map {
            $0.rank == entry.rank && $0.nickname == entry.nickname && $0.score == entry.score
        } ?? false)
        return HStack(spacing: compact ? 4 : 10) {
            Text("\(entry.rank)")
                .font(.system(size: compact ? 12 : 14, weight: .heavy, design: .rounded))
                .foregroundColor(entry.rank <= 3 ? Theme.gift : Theme.inkSoft)
                .frame(minWidth: compact ? 18 : 30, alignment: .trailing)
            if !compact {
                Image(systemName: Worldwide.symbol(for: entry.platform))
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(Theme.inkSoft)
                    .frame(width: 18)
            }
            Text(entry.nickname)
                .font(.system(size: compact ? 12 : 15, weight: isMe ? .heavy : .semibold, design: .rounded))
                .foregroundColor(Theme.ink)
                .lineLimit(1)
            Spacer(minLength: 4)
            Text("\(entry.score)")
                .font(.system(size: compact ? 12 : 15, weight: .heavy, design: .rounded))
                .foregroundColor(Theme.ink)
                .monospacedDigit()
        }
        .padding(.horizontal, compact ? 6 : 14)
        .padding(.vertical, compact ? 5 : 9)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isMe ? Theme.gift.opacity(0.22) : Theme.card.opacity(0.85))
        )
        .accessibilityElement(children: .combine)
    }

    // MARK: - Controls

    private func tab(_ title: LocalizedStringKey, _ which: Worldwide.Board) -> some View {
        Button {
            Haptics.tap()
            board = which
        } label: {
            Text(title)
                .font(.system(size: compact ? 12 : 14, weight: .bold, design: .rounded))
                .foregroundColor(board == which ? .white : Theme.inkSoft)
                .frame(maxWidth: .infinity)
                .padding(.vertical, compact ? 6 : 9)
                .background(Capsule().fill(board == which ? Theme.gift : Theme.card))
        }
        .buttonStyle(FocusLiftStyle())
    }
}

/// One line on the game-over card about the game just sent to the Worldwide board.
struct WorldwidePostingLine: View {
    @ObservedObject var worldwide = Worldwide.shared

    var body: some View {
        if let posting = worldwide.lastPosting {
            Group {
                switch posting {
                case .sending: Text("Posting to Worldwide…")
                case .posted(let rank?): Text("Worldwide: #\(rank) this week")
                case .posted(nil): Text("Posted to Worldwide")
                case .signedOut: Text("Sign in to Game Center to post to Worldwide.")
                case .waiting: Text("Couldn't post to Worldwide. It'll try again later.")
                case .failed: Text("Couldn't post this game to Worldwide.")
                }
            }
            .font(.system(size: 12, weight: .semibold, design: .rounded))
            .foregroundColor(Theme.inkSoft)
            .multilineTextAlignment(.center)
        }
    }
}
