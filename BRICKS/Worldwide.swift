import SwiftUI
import CryptoKit
import DeviceCheck
#if os(iOS)
import UIKit
#endif

/// The Worldwide board: one high-score table for every BRICKS! player, on every Apple
/// device and Android, kept by the leaderboard server in `leaderboard/` (its README is the
/// API). Game Center stays for achievements and friends.
///
/// Opt-in: nothing is sent until the player picks a nickname. The server only takes games
/// it can verify, so each device proves itself with App Attest; a device that can't (most
/// Macs, simulators) can still read the board but not post to it.
///
/// The player ID is the player's credential. It rides in the iCloud key-value store, so
/// every device on the same iCloud account is the same entry, and is never shown or logged.
/// App Attest keys belong to one device, so those stay in this device's own defaults.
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

    /// What happened to the last game sent, for the game-over card.
    enum Posting: Equatable {
        case sending
        case posted(weeklyRank: Int?)
        /// This device can't prove its games are genuine, so the server won't take them.
        case cantVerify
        /// Not sent yet (offline, or the server asked to wait); it goes up later.
        case waiting
        /// Turned down for good.
        case failed
    }

    @Published private(set) var playerId: String?
    @Published private(set) var nickname: String?
    @Published private(set) var lastPosting: Posting?
    @Published private(set) var boards: [Board: [Entry]] = [:]
    @Published private(set) var mine: [Board: Entry] = [:]
    @Published private(set) var loadFailed = false
    /// The game the posting line is about: the last one to end here.
    private var postingGameId: String?

    var isJoined: Bool { playerId != nil }

    /// Whether this device can prove its games: App Attest, with a production key. Builds
    /// from Xcode attest in the development environment, which the server turns away.
    var canVerify: Bool { DCAppAttestService.shared.isSupported }

    private let defaults = UserDefaults.standard
    private let cloud = NSUbiquitousKeyValueStore.default
    private var sending = false

    private enum Key {
        static let player = "bricks.worldwide.player"       // [id, nickname], local and iCloud
        static let attestKey = "bricks.worldwide.attestKey" // [playerId: keyId], this device only
        static let pending = "bricks.worldwide.pending"     // [RunRecord] not yet accepted
    }

    private init() {
        loadPlayer()
        NotificationCenter.default.addObserver(
            forName: NSUbiquitousKeyValueStore.didChangeExternallyNotification, object: cloud, queue: .main
        ) { [weak self] note in
            let reason = note.userInfo?[NSUbiquitousKeyValueStoreChangeReasonKey] as? Int
            let keys = note.userInfo?[NSUbiquitousKeyValueStoreChangedKeysKey] as? [String] ?? []
            let leftElsewhere = reason == NSUbiquitousKeyValueStoreServerChange && keys.contains(Key.player)
            Task { @MainActor in self?.loadPlayer(leftElsewhere: leftElsewhere) }
        }
    }

    // MARK: - The player

    /// Takes the player from iCloud if another device joined (or left), else from here.
    /// This device's own copy covers a first launch before iCloud has caught up; once iCloud
    /// reports the player gone (`leftElsewhere`), it goes here too.
    private func loadPlayer(leftElsewhere: Bool = false) {
        if leftElsewhere, cloud.object(forKey: Key.player) == nil, defaults.object(forKey: Key.player) != nil {
            defaults.removeObject(forKey: Key.player)
            defaults.removeObject(forKey: Key.pending)
            defaults.removeObject(forKey: Key.attestKey)
            playerId = nil
            nickname = nil
            mine = [:]
            lastPosting = nil
            return
        }
        let saved = (cloud.array(forKey: Key.player) ?? defaults.array(forKey: Key.player)) as? [String]
        if let saved, saved.count == 2 {
            playerId = saved[0]
            nickname = saved[1]
        } else if cloud.object(forKey: Key.player) != nil || defaults.object(forKey: Key.player) != nil {
            playerId = nil
            nickname = nil
        }
    }

    private func savePlayer(id: String?, nickname: String?) {
        playerId = id
        self.nickname = nickname
        if let id, let nickname {
            defaults.set([id, nickname], forKey: Key.player)
            cloud.set([id, nickname], forKey: Key.player)
        } else {
            defaults.removeObject(forKey: Key.player)
            cloud.removeObject(forKey: Key.player)
            defaults.removeObject(forKey: Key.pending)
        }
        cloud.synchronize()
    }

    enum JoinError: Error, Equatable {
        case nickname(String)   // the server's reason: length, characters, blocked
        case cantVerify
        case network
    }

    func join(nickname raw: String) async -> JoinError? {
        let name = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            let (status, json) = try await request("POST", "/v1/players", body: ["nickname": name])
            if status == 201, let id = json["playerId"] as? String, let nick = json["nickname"] as? String {
                savePlayer(id: id, nickname: nick)
                Task { await sendPending() }
                return nil
            }
            if status == 422 { return .nickname(json["reason"] as? String ?? "blocked") }
            return .network
        } catch {
            return .network
        }
    }

    func rename(to raw: String) async -> JoinError? {
        guard let playerId else { return .network }
        let name = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let body = Signed(action: "rename", playerId: playerId, platform: Self.platform,
                          nickname: name, ts: Int(Date().timeIntervalSince1970))
        do {
            let (status, json) = try await signedRequest("PATCH", "/v1/players/\(playerId)", body)
            switch status {
            case 200:
                savePlayer(id: playerId, nickname: json["nickname"] as? String ?? name)
                return nil
            case 422: return .nickname(json["reason"] as? String ?? "blocked")
            case 403: return .cantVerify
            case 404: savePlayer(id: nil, nickname: nil); return .network
            default: return .network
            }
        } catch {
            return error as? JoinError ?? .network
        }
    }

    /// Leaves the board: the server deletes the nickname, every score and this player's
    /// device keys. Possession of the player ID is enough, so no device is ever stuck.
    func leave() async -> Bool {
        guard let playerId else { return true }
        let body = Signed(action: "delete", playerId: playerId, platform: Self.platform,
                          nickname: nil, ts: Int(Date().timeIntervalSince1970))
        do {
            let data = try Self.canonical(body)
            let (status, _) = try await request("DELETE", "/v1/players/\(playerId)", raw: data)
            guard status == 200 || status == 404 else { return false }
        } catch {
            return false
        }
        savePlayer(id: nil, nickname: nil)
        defaults.removeObject(forKey: Key.attestKey)
        mine = [:]
        await load()
        return true
    }

    // MARK: - Games

    /// A game that ended on this device. Kept until the server has it, so a game finished
    /// offline goes up later.
    func record(_ run: RunRecord) {
        guard isJoined else { return }
        var pending = loadPending()
        pending.append(run)
        // Seven days is as late as the server takes a game.
        let week = Int(Date().timeIntervalSince1970) - 7 * 86_400 + 600
        savePending(Array(pending.filter { $0.endedAt > week }.suffix(20)))
        postingGameId = run.gameId
        lastPosting = canVerify ? .sending : .cantVerify
        Task { await sendPending() }
    }

    /// A new game has started: the game-over card has nothing to say about it yet.
    func gameStarted() {
        postingGameId = nil
        lastPosting = nil
    }

    /// Sends what's waiting, oldest first. Called after each game and on coming back to
    /// the foreground.
    func sendPending() async {
        guard !sending, let playerId else { return }
        sending = true
        defer { sending = false }
        var waits = 0
        while let run = loadPending().first {
            let outcome = await submit(run, playerId: playerId)
            switch outcome {
            case .done(let posting):
                dropPending(run.gameId)
                if run.gameId == postingGameId { lastPosting = posting }
            case .wait(let seconds) where waits < 25:
                // One game every few seconds: the server says how long, so wait and go on
                // with the rest of the queue.
                waits += 1
                try? await Task.sleep(nanoseconds: UInt64(seconds) * 1_000_000_000)
            case .wait, .later:
                if lastPosting == .sending { lastPosting = .waiting }
                return
            }
        }
        await load()
    }

    private enum Outcome { case done(Posting), wait(Int), later }

    private func submit(_ run: RunRecord, playerId: String, retried: Bool = false) async -> Outcome {
        guard canVerify else { return .done(.cantVerify) }
        let body = ScoreBody(playerId: playerId, platform: Self.platform, appVersion: Self.appVersion,
                             score: run.score, lines: run.lines, moves: run.moves,
                             durationSeconds: run.durationSeconds, gameId: run.gameId, endedAt: run.endedAt)
        do {
            let (status, json) = try await signedRequest("POST", "/v1/scores", body)
            switch status {
            case 201:
                // A game that ended last week went on last week's board: no "this week" rank.
                let thisWeek = (json["week"] as? String).map { $0 == Self.currentWeek() } ?? true
                let weekly = thisWeek ? (json["weekly"] as? [String: Any])?["rank"] as? Int : nil
                return .done(.posted(weeklyRank: weekly))
            case 409:
                // Sent already (from here or the other device that carried this game).
                return .done(.posted(weeklyRank: nil))
            case 401 where !retried:
                // The server doesn't know this device's key (or it fell out of step):
                // attest a new one and try once more.
                forgetKey()
                return await submit(run, playerId: playerId, retried: true)
            case 403:
                return .done(.cantVerify)
            case 404:
                savePlayer(id: nil, nickname: nil)
                return .done(.failed)
            case 429:
                let seconds = json["retryAfter"] as? Int ?? 5
                return seconds <= 10 ? .wait(max(1, seconds)) : .later
            case 500...:
                return .later
            default:
                // Turned down for good (implausible, too old): don't keep sending it.
                return .done(.failed)
            }
        } catch JoinError.cantVerify {
            return .done(.cantVerify)
        } catch {
            return .later
        }
    }

    private func loadPending() -> [RunRecord] {
        defaults.data(forKey: Key.pending).flatMap { try? JSONDecoder().decode([RunRecord].self, from: $0) } ?? []
    }

    private func savePending(_ runs: [RunRecord]) {
        defaults.set(try? JSONEncoder().encode(runs), forKey: Key.pending)
    }

    private func dropPending(_ gameId: String) {
        savePending(loadPending().filter { $0.gameId != gameId })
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
                if let playerId {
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

    // MARK: - App Attest

    /// This device's key for the current player, attesting a new one if there isn't one.
    private func attestedKey(for playerId: String) async throws -> String {
        let service = DCAppAttestService.shared
        guard service.isSupported else { throw JoinError.cantVerify }
        var keys = defaults.dictionary(forKey: Key.attestKey) as? [String: String] ?? [:]
        if let key = keys[playerId] { return key }

        let keyId = try await service.generateKey()
        let (s, challenge) = try await request("POST", "/v1/attest/challenge")
        guard s == 200, let text = challenge["challenge"] as? String else { throw JoinError.network }
        let attestation: Data
        do {
            attestation = try await service.attestKey(keyId, clientDataHash: Data(SHA256.hash(data: Data(text.utf8))))
        } catch {
            // Apple's attestation server unreachable, or this device turned down.
            throw (error as? DCError)?.code == .serverUnavailable ? JoinError.network : JoinError.cantVerify
        }
        let (status, _) = try await request("POST", "/v1/attest/apple", body: [
            "playerId": playerId, "keyId": keyId, "challenge": text,
            "attestationObject": attestation.base64EncodedString(),
        ])
        guard status == 201 else { throw status == 401 ? JoinError.cantVerify : JoinError.network }
        keys = [playerId: keyId]
        defaults.set(keys, forKey: Key.attestKey)
        return keyId
    }

    private func forgetKey() {
        defaults.removeObject(forKey: Key.attestKey)
    }

    // MARK: - Requests

    private struct ScoreBody: Codable {
        var playerId: String
        var platform: String
        var appVersion: String
        var score: Int
        var lines: Int
        var moves: Int
        var durationSeconds: Int
        var gameId: String
        var endedAt: Int
        var proof: Proof? = nil
    }

    private struct Signed: Codable {
        var action: String
        var playerId: String
        var platform: String
        var nickname: String?
        var ts: Int
        var proof: Proof? = nil
    }

    private struct Proof: Codable {
        var kind = "appattest"
        var keyId: String
        var assertion: String
    }

    /// Signs the body (App Attest assertion over SHA-256 of its canonical JSON without the
    /// proof) and sends it.
    private func signedRequest<Body: Codable>(_ method: String, _ path: String, _ body: Body) async throws -> (Int, [String: Any]) {
        guard let playerId else { throw JoinError.network }
        let unsigned = try Self.canonical(body)
        let keyId = try await attestedKey(for: playerId)
        let assertion: Data
        do {
            assertion = try await DCAppAttestService.shared.generateAssertion(
                keyId, clientDataHash: Data(SHA256.hash(data: unsigned)))
        } catch {
            // Only a key this device no longer has is worth replacing: every new key takes
            // one of the player's slots on the server.
            if (error as? DCError)?.code == .invalidKey { forgetKey() }
            throw JoinError.network
        }
        var object = try JSONSerialization.jsonObject(with: unsigned) as? [String: Any] ?? [:]
        object["proof"] = ["kind": "appattest", "keyId": keyId, "assertion": assertion.base64EncodedString()]
        return try await request(method, path, raw: try JSONSerialization.data(withJSONObject: object))
    }

    /// The bytes the server rebuilds and checks the signature over: keys sorted, no
    /// whitespace, `/` unescaped, integers only.
    static func canonical<Body: Encodable>(_ body: Body) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try encoder.encode(body)
    }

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
