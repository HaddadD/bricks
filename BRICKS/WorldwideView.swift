import SwiftUI

/// The Worldwide board: this week's and all-time top 100 from every device, joining with
/// a nickname, changing it, and leaving (which deletes everything the server has).
struct WorldwideView: View {
    @ObservedObject var worldwide = Worldwide.shared
    @Environment(\.dismiss) private var dismiss

    @State private var board: Worldwide.Board = .weekly
    @State private var name = ""
    @State private var editing = false
    @State private var busy = false
    @State private var problem: LocalizedStringKey?
    @State private var confirmingLeave = false
    @State private var loaded = false

    private var scale: CGFloat { Platform.uiScale }

    var body: some View {
        ZStack {
            LinearGradient(colors: [Theme.backgroundTop, Theme.backgroundBottom], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 14) {
                    header
                    you
                    picker
                    list
                }
                .padding(.horizontal, compact ? 4 : 20)
                .padding(.vertical, compact ? 4 : 18)
                #if os(tvOS)
                .frame(maxWidth: 900)
                #endif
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
        .alert("Leave the Worldwide board?", isPresented: $confirmingLeave) {
            Button("Cancel", role: .cancel) { }
            Button("Leave", role: .destructive) { Task { await leave() } }
        } message: {
            Text("Your nickname and every score you've posted will be deleted.")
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
        ZStack {
            Text("Worldwide")
                .font(.system(size: compact ? 17 : 22, weight: .black, design: .rounded))
                .foregroundColor(Theme.ink)
            if Platform.sheetsNeedDoneButton && !compact {
                Button("Done") { dismiss() }
                    #if os(macOS) || os(visionOS)
                    .keyboardShortcut(.defaultAction)
                    #endif
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
    }

    /// Joining, or who you are and where you stand.
    @ViewBuilder
    private var you: some View {
        VStack(spacing: 10) {
            if let nickname = worldwide.nickname, !editing {
                Text("Playing as \(nickname)")
                    .font(.system(size: 15, weight: .bold, design: .rounded))
                    .foregroundColor(Theme.ink)
                    .multilineTextAlignment(.center)
                if let me = worldwide.mine[board] {
                    Text("You: #\(me.rank)")
                        .font(.system(size: 13, weight: .semibold, design: .rounded))
                        .foregroundColor(Theme.inkSoft)
                }
                HStack(spacing: 8) {
                    pill("Change nickname") { name = nickname; problem = nil; editing = true }
                    pill("Leave", destructive: true) { confirmingLeave = true }
                }
            } else {
                if !worldwide.isJoined {
                    Text("One board for everyone who plays BRICKS!, on Apple devices and Android.")
                        .font(.system(size: 14, weight: .semibold, design: .rounded))
                        .foregroundColor(Theme.ink)
                        .multilineTextAlignment(.center)
                    Text("Pick a nickname to put your scores on it. Only your nickname and scores are shared, and you can leave any time.")
                        .font(.system(size: 12, weight: .medium, design: .rounded))
                        .foregroundColor(Theme.inkSoft)
                        .multilineTextAlignment(.center)
                }
                TextField("Nickname", text: $name)
                    #if !os(watchOS) && !os(tvOS)
                    .textFieldStyle(.roundedBorder)
                    #endif
                    #if os(iOS)
                    .textInputAutocapitalization(.words)
                    #endif
                    .autocorrectionDisabled()
                    .frame(maxWidth: 280)
                    .onSubmit { Task { await submitName() } }
                HStack(spacing: 8) {
                    if editing { pill("Cancel") { editing = false; problem = nil } }
                    pill(editing ? "Save" : "Join", prominent: true) { Task { await submitName() } }
                        .disabled(busy || name.trimmingCharacters(in: .whitespaces).count < 3)
                }
            }
            if let problem {
                Text(problem)
                    .font(.system(size: 12, weight: .semibold, design: .rounded))
                    .foregroundColor(Color(hex: 0xE8555F))
                    .multilineTextAlignment(.center)
            }
            if !worldwide.canVerify {
                Text("This device can't verify its games, so it can't post scores. You can still follow the board.")
                    .font(.system(size: 11, weight: .medium, design: .rounded))
                    .foregroundColor(Theme.inkSoft)
                    .multilineTextAlignment(.center)
            }
        }
        .padding(compact ? 8 : 16)
        .frame(maxWidth: .infinity)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Theme.card))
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

    private func pill(_ title: LocalizedStringKey, prominent: Bool = false, destructive: Bool = false,
                      action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: compact ? 12 : 14, weight: .bold, design: .rounded))
                .foregroundColor(prominent ? .white : destructive ? Color(hex: 0xE8555F) : Theme.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .padding(.horizontal, compact ? 10 : 16)
                .padding(.vertical, compact ? 6 : 9)
                .background(Capsule().fill(prominent ? Theme.gift : Theme.emptyCell.opacity(0.6)))
        }
        .buttonStyle(FocusLiftStyle())
    }

    // MARK: - Actions

    private func submitName() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        problem = nil
        let error = editing ? await worldwide.rename(to: name) : await worldwide.join(nickname: name)
        switch error {
        case nil:
            editing = false
            name = ""
            await worldwide.load()
        case .nickname(let reason):
            switch reason {
            case "length": problem = "Use 3 to 16 letters or numbers."
            case "characters": problem = "Use letters, numbers, spaces, - _ or . only."
            default: problem = "That nickname isn't allowed. Try another."
            }
        case .cantVerify:
            problem = "This device can't verify its games, so it can't post scores. You can still follow the board."
        case .network:
            problem = "Couldn't reach the Worldwide board. Check your connection and try again."
        }
    }

    private func leave() async {
        busy = true
        defer { busy = false }
        if !(await worldwide.leave()) {
            problem = "Couldn't reach the Worldwide board. Check your connection and try again."
        }
    }
}

/// One line on the game-over card about the game just sent to the Worldwide board.
struct WorldwidePostingLine: View {
    @ObservedObject var worldwide = Worldwide.shared

    var body: some View {
        if worldwide.isJoined, let posting = worldwide.lastPosting {
            Group {
                switch posting {
                case .sending: Text("Posting to Worldwide…")
                case .posted(let rank?): Text("Worldwide: #\(rank) this week")
                case .posted(nil): Text("Posted to Worldwide")
                case .cantVerify: Text("This device can't post to Worldwide.")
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
