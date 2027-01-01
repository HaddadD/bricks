import SwiftUI
import GameKit
#if os(iOS)
import UIKit
#endif

/// The Worldwide board: one high-score table for every BRICKS! player, on every Apple
/// device and Android, kept by the leaderboard server in `leaderboard/` (its README is the
/// API). Game Center stays for achievements and friends.
///
/// A game that goes to Game Center goes here too (Wilson, 2026-12-06): every player signed
/// in to Game Center is on the board, under their Game Center alias, with nothing to join
/// or leave. The server checks the sign-in with Apple (Game Center's identity signature),
/// so it works on every device Game Center does, Macs included.
///
/// The player ID the server hands back is the player's credential: never shown or logged.
/// The account is the player, so every device signed in to the same Game Center account
/// gets the same ID. watchOS can't make Game Center's identity signature, so the Watch
/// posts as the player its iPhone signed in as, which the iPhone hands it directly (see
/// `GameSync`).
@MainActor
final class Worldwide: ObservableObject {
    static let shared = Worldwide()

    static let server = URL(string: "https://bricks-leaderboard.wilsonlam-ca.workers.dev")!

    enum Board: String, CaseIterable, Identifiable {
        case weekly, alltime
        var id: String { rawValue }
    }

    struct Entry: Decodable, Identifiable, Equatable {
        var rank: Int
        var nickname: String
        var score: Int
        var platform: String
        var verified: Bool
        var you: Bool?
        var id: String { "\(rank)-\(nickname)-\(score)-\(platform)" }
    }

    /// Where this device stands with the board.
    enum Status: Equatable {
        /// Not signed in to Game Center: the board can be read, not posted to.
        case signedOut
        case signingIn
        case signedIn
        /// Signed in to Game Center, but the board couldn't check it (offline, or Apple
        /// unreachable). Tried again on the next return to the app.
        case unavailable
    }

    /// What happened to the last game sent, for the game-over card.
    enum Posting: Equatable {
        case sending
        case posted(weeklyRank: Int?)
        /// Not signed in to Game Center, so the game didn't go up.
        case signedOut
        /// Not sent yet (offline, or the server asked to wait); it goes up later.
        case waiting
        /// Turned down for good.
        case failed
    }

    @Published private(set) var status: Status = .signedOut
    @Published private(set) var nickname: String?
    @Published private(set) var lastPosting: Posting?
    @Published private(set) var boards: [Board: [Entry]] = [:]
    @Published private(set) var mine: [Board: Entry] = [:]
    @Published private(set) var loadFailed = false
    /// The game the posting line is about: the last one to end here.
    private var postingGameId: String?

    private var account: Account?
    private let defaults = UserDefaults.standard
    private var sending = false
    private var signingIn: Task<Void, Never>?

    /// The board's player for a Game Center account.
    private struct Account: Codable, Equatable {
        var teamPlayerID: String
        var playerId: String
        var nickname: String
    }

    /// A finished game waiting to go up, with the Game Center account it was played on.
    private struct Queued: Codable, Equatable {
        var teamPlayerID: String
        var run: RunRecord
    }

    private enum Key {
        static let account = "bricks.worldwide.account"   // Account, here and in iCloud
        static let handed = "bricks.worldwide.handed"     // Account from the iPhone, on the Watch
        static let queue = "bricks.worldwide.queue"       // [Queued] not yet accepted
        /// From before accounts (1.8): [playerId, nickname], here and in iCloud. Sent once
        /// with the first sign-in so the server carries that player's scores over.
        static let legacyPlayer = "bricks.worldwide.player"
        static let legacy = ["bricks.worldwide.player", "bricks.worldwide.attestKey", "bricks.worldwide.pending"]
    }

    private init() {
        account = defaults.data(forKey: Key.account).flatMap { try? JSONDecoder().decode(Account.self, from: $0) }
        nickname = account?.nickname
    }

    /// The Game Center player this device would post as. On the Watch, which can't read
    /// its own player ID, an empty ID stands for "whoever the iPhone's account turns
    /// out to be": a game finished before that account arrives waits for it.
    private var teamPlayerID: String? {
        guard GKLocalPlayer.local.isAuthenticated else { return nil }
        #if os(watchOS)
        return account?.teamPlayerID ?? ""
        #else
        return GKLocalPlayer.local.teamPlayerID
        #endif
    }

    // MARK: - The player

    /// Signs in to the board as the Game Center player, whenever Game Center says someone
    /// is signed in (and on each return to the app until it works). Each sign-in also picks
    /// up a changed alias.
    func signIn() async {
        if let signingIn { return await signingIn.value }
        let task = Task { await performSignIn() }
        signingIn = task
        await task.value
        signingIn = nil
    }

    #if os(watchOS)
    /// The iPhone's account has arrived: keep it, and send any games that waited for it.
    func receive(account data: Data) async {
        let decoder = JSONDecoder()
        guard let new = try? decoder.decode(Account.self, from: data) else { return }
        // It comes with every game the iPhone sends, so usually there's nothing new.
        let old = defaults.data(forKey: Key.handed).flatMap { try? decoder.decode(Account.self, from: $0) }
        if new == old { return }
        defaults.set(data, forKey: Key.handed)
        await sendPending()
    }

    /// The Watch takes the player its iPhone signed in as.
    private func performSignIn() async {
        guard GKLocalPlayer.local.isAuthenticated else { return signedOut() }
        let shared = defaults.data(forKey: Key.handed).flatMap { try? JSONDecoder().decode(Account.self, from: $0) }
        if shared != account {
            mine = [:]
            save(shared)
        }
        status = shared == nil ? .signedOut : .signedIn
    }
    #else
    private func performSignIn() async {
        let local = GKLocalPlayer.local
        guard local.isAuthenticated else { return signedOut() }
        let teamPlayerID = local.teamPlayerID
        if account?.teamPlayerID != teamPlayerID {
            // Someone else is signed in to Game Center now: their games aren't this player's.
            account = nil
            nickname = nil
            mine = [:]
        }
        if status != .signedIn { status = .signingIn }
        do {
            let (publicKeyURL, signature, salt, timestamp) = try await local.fetchItemsForIdentityVerificationSignature()
            var body: [String: Any] = [
                "platform": Self.platform,
                "nickname": local.alias,
                "identity": [
                    "kind": "gamecenter",
                    "teamPlayerId": teamPlayerID,
                    "bundleId": Bundle.main.bundleIdentifier ?? "",
                    "publicKeyUrl": publicKeyURL.absoluteString,
                    "signature": signature.base64EncodedString(),
                    "salt": salt.base64EncodedString(),
                    "timestamp": Int(timestamp),
                ] as [String: Any],
            ]
            if let legacy = legacyPlayerId { body["playerId"] = legacy }
            let (status, json) = try await request("POST", "/v1/players", body: body)
            guard status == 200, let id = json["playerId"] as? String, let name = json["nickname"] as? String else {
                self.status = account == nil ? .unavailable : .signedIn
                return
            }
            let new = Account(teamPlayerID: teamPlayerID, playerId: id, nickname: name)
            save(new)
            // For a Watch still on 1.8 or earlier, which looks for it here.
            if let data = try? JSONEncoder().encode(new) { NSUbiquitousKeyValueStore.default.set(data, forKey: Key.account) }
            forgetLegacy()
            self.status = .signedIn
        } catch {
            self.status = account == nil ? .unavailable : .signedIn
        }
    }
    #endif

    /// Game Center says nobody's signed in here: nothing goes up from this device until
    /// someone is. (Other devices, and the copy in iCloud, are left alone.)
    func signedOut() {
        status = .signedOut
        if account != nil { save(nil) }
        mine = [:]
    }

    private func save(_ new: Account?) {
        account = new
        nickname = new?.nickname
        if let new, let data = try? JSONEncoder().encode(new) {
            defaults.set(data, forKey: Key.account)
        } else {
            defaults.removeObject(forKey: Key.account)
        }
        #if os(iOS)
        if new != nil { GameSync.shared.shareAccount() }
        #endif
    }

    /// The account as saved here, for `GameSync` to hand to the Watch.
    nonisolated static var savedAccount: Data? { UserDefaults.standard.data(forKey: Key.account) }

    private var legacyPlayerId: String? {
        let cloud = NSUbiquitousKeyValueStore.default
        let saved = (defaults.array(forKey: Key.legacyPlayer) ?? cloud.array(forKey: Key.legacyPlayer)) as? [String]
        return saved?.first
    }

    private func forgetLegacy() {
        let cloud = NSUbiquitousKeyValueStore.default
        for key in Key.legacy {
            defaults.removeObject(forKey: key)
            cloud.removeObject(forKey: key)
        }
    }

    // MARK: - Games

    // Live updates are best effort. Never let a failed snapshot block the final queue.
    private var lastProgress: (player: String, game: String, score: Int, time: Int)?

    func progress(_ run: RunRecord) {
        guard status == .signedIn, let account, teamPlayerID == account.teamPlayerID,
              !sending, run.score > 0 else { return }
        if let last = lastProgress, last.player == account.playerId, last.game == run.gameId,
           run.score <= last.score || run.endedAt - last.time < 60 { return }
        lastProgress = (account.playerId, run.gameId, run.score, run.endedAt)
        Task {
            guard self.account == account, self.teamPlayerID == account.teamPlayerID else { return }
            _ = await submit(run, playerId: account.playerId, live: true)
        }
    }

    /// A game that ended on this device. Like Game Center's leaderboards, the board only
    /// takes it from a signed-in player; it's kept until the server has it, so a game
    /// finished offline goes up later.
    func record(_ run: RunRecord) {
        postingGameId = run.gameId
        guard let teamPlayerID else {
            lastPosting = .signedOut
            return
        }
        var queue = loadQueue()
        queue.append(Queued(teamPlayerID: teamPlayerID, run: run))
        // Seven days is as late as the server takes a game.
        let week = Int(Date().timeIntervalSince1970) - 7 * 86_400 + 600
        saveQueue(Array(queue.filter { $0.run.endedAt > week }.suffix(20)))
        lastPosting = .sending
        Task { await sendPending() }
    }

    /// A new game has started: the game-over card has nothing to say about it yet.
    func gameStarted() {
        postingGameId = nil
        lastPosting = nil
    }

    /// Sends what's waiting, oldest first, signing in first if that hasn't happened yet.
    /// Called after each game and on coming back to the foreground.
    func sendPending() async {
        guard GKLocalPlayer.local.isAuthenticated, !sending else { return }
        sending = true
        let emptied = await sendQueue()
        // Not sending any more: a game that ends while the boards load is sent straight away.
        sending = false
        if emptied { await load() }
    }

    /// Sends the queue; true once nothing that can go up now is left in it.
    private func sendQueue() async -> Bool {
        var waits = 0
        var signedInAgain = false
        while true {
            #if os(watchOS)
            let refresh = true // cheap: it reads what the iPhone sent
            #else
            // Also when Game Center switched to someone else while the app was open.
            let refresh = account == nil || status != .signedIn
                || account?.teamPlayerID != GKLocalPlayer.local.teamPlayerID
            #endif
            if refresh { await signIn() }
            guard let account else { stillWaiting(); return false }
            // Games played on another Game Center account stay off this one's entry (and
            // wait in the queue in case that player signs in here again).
            guard let queued = loadQueue().first(where: {
                $0.teamPlayerID == account.teamPlayerID || (Self.isWatch && $0.teamPlayerID.isEmpty)
            }) else { break }
            switch await submit(queued.run, playerId: account.playerId) {
            case .done(let posting):
                drop(queued.run.gameId)
                if queued.run.gameId == postingGameId { lastPosting = posting }
            case .wait(let seconds) where waits < 25:
                // One game every few seconds: the server says how long, so wait and go on
                // with the rest of the queue.
                waits += 1
                try? await Task.sleep(nanoseconds: UInt64(seconds) * 1_000_000_000)
            case .signInAgain where !signedInAgain && !Self.isWatch:
                // The server doesn't know this player (deleted, or idle too long): sign in
                // afresh at the top of the loop, once.
                signedInAgain = true
                save(nil)
            case .wait, .signInAgain, .later:
                stillWaiting()
                return false
            }
        }
        return true
    }

    private static var isWatch: Bool {
        #if os(watchOS)
        return true
        #else
        return false
        #endif
    }

    private func stillWaiting() {
        if lastPosting == .sending { lastPosting = .waiting }
    }

    private enum Outcome { case done(Posting), wait(Int), signInAgain, later }

    private func submit(_ run: RunRecord, playerId: String, live: Bool = false) async -> Outcome {
        let body: [String: Any] = [
            "playerId": playerId, "platform": Self.platform, "appVersion": Self.appVersion,
            "score": run.score, "lines": run.lines, "moves": run.moves,
            "durationSeconds": run.durationSeconds, "gameId": run.gameId,
            (live ? "savedAt" : "endedAt"): run.endedAt,
        ]
        do {
            let (status, json) = try await request("POST", live ? "/v1/progress" : "/v1/scores", body: body)
            switch status {
            case 201:
                // A game that ended last week went on last week's board: no "this week" rank.
                let thisWeek = (json["week"] as? String).map { $0 == Self.currentWeek() } ?? true
                let weekly = thisWeek ? (json["weekly"] as? [String: Any])?["rank"] as? Int : nil
                return .done(.posted(weeklyRank: weekly))
            case 409:
                // Sent already (from here or the other device that carried this game).
                return .done(.posted(weeklyRank: nil))
            case 403, 404:
                return .signInAgain
            case 429:
                let seconds = json["retryAfter"] as? Int ?? 5
                return seconds <= 10 ? .wait(max(1, seconds)) : .later
            case 500...:
                return .later
            default:
                // Turned down for good (implausible, too old): don't keep sending it.
                return .done(.failed)
            }
        } catch {
            return .later
        }
    }

    private func loadQueue() -> [Queued] {
        defaults.data(forKey: Key.queue).flatMap { try? JSONDecoder().decode([Queued].self, from: $0) } ?? []
    }

    private func saveQueue(_ queue: [Queued]) {
        defaults.set(try? JSONEncoder().encode(queue), forKey: Key.queue)
    }

    private func drop(_ gameId: String) {
        saveQueue(loadQueue().filter { $0.run.gameId != gameId })
    }

    // MARK: - Boards

    func load() async {
        var failed = false
        for board in Board.allCases {
            do {
                let (status, json) = try await request("GET", "/v1/boards/\(board.rawValue)?limit=100")
                if status == 200, let entries = json["entries"] {
                    boards[board] = try Self.decode([Entry].self, entries)
                } else {
                    failed = true
                }
                if let playerId = account?.playerId {
                    let (s, around) = try await request("GET", "/v1/boards/\(board.rawValue)/around/\(playerId)?count=0")
                    if s == 200, let me = around["me"], !(me is NSNull) {
                        mine[board] = try Self.decode(Entry.self, me)
                    } else {
                        mine[board] = nil
                    }
                }
            } catch {
                failed = true
            }
        }
        loadFailed = failed
    }

    // MARK: - Requests

    private func request(_ method: String, _ path: String, body: [String: Any]) async throws -> (Int, [String: Any]) {
        try await request(method, path, raw: try JSONSerialization.data(withJSONObject: body))
    }

    private func request(_ method: String, _ path: String, raw: Data? = nil) async throws -> (Int, [String: Any]) {
        var req = URLRequest(url: URL(string: path, relativeTo: Self.server)!)
        req.httpMethod = method
        req.timeoutInterval = 20
        if let raw {
            req.httpBody = raw
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await URLSession.shared.data(for: req)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        return (status, json)
    }

    private static func decode<T: Decodable>(_ type: T.Type, _ object: Any) throws -> T {
        try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: object))
    }

    /// The current weekly board, as the server names it: the Monday (UTC) it started.
    static func currentWeek(_ now: Date = Date()) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let weekday = calendar.component(.weekday, from: now)   // 1 = Sunday
        let monday = calendar.date(byAdding: .day, value: -((weekday + 5) % 7), to: now)!
        let d = calendar.dateComponents([.year, .month, .day], from: monday)
        return String(format: "%04d-%02d-%02d", d.year!, d.month!, d.day!)
    }

    // MARK: - This device

    static let platform: String = {
        #if os(macOS)
        return "macos"
        #elseif os(tvOS)
        return "tvos"
        #elseif os(visionOS)
        return "visionos"
        #elseif os(watchOS)
        return "watchos"
        #elseif os(iOS)
        return UIDevice.current.userInterfaceIdiom == .pad ? "ipados" : "ios"
        #else
        return "ios"
        #endif
    }()

    static let appVersion: String = {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }()

    /// The SF Symbol for the device a score was played on.
    static func symbol(for platform: String) -> String {
        switch platform {
        case "ipados": return "ipad"
        case "macos": return "laptopcomputer"
        case "tvos": return "appletv"
        case "visionos": return "visionpro"
        case "watchos": return "applewatch"
        case "android": return "smartphone"
        default: return "iphone"
        }
    }
}
