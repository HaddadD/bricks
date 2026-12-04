import Foundation

/// Dotted version numbers ("1.6", "1.10.2"), compared part by part as numbers so 1.10 is
/// newer than 1.9 and 1.6 equals 1.6.0.
enum AppVersion {
    static func isOlder(_ version: String, than other: String) -> Bool {
        let a = parts(version), b = parts(other)
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0, y = i < b.count ? b[i] : 0
            if x != y { return x < y }
        }
        return false
    }

    /// Whether the App Store copy must be updated before play: only when the store has a
    /// newer version that this device can actually install. A store version that needs a
    /// newer OS than the device runs never blocks, since the player couldn't get it.
    static func mustUpdate(installed: String, store: String,
                           storeMinimumOS: String?, deviceOS: String) -> Bool {
        guard isOlder(installed, than: store) else { return false }
        if let storeMinimumOS, isOlder(deviceOS, than: storeMinimumOS) { return false }
        return true
    }

    private static func parts(_ version: String) -> [Int] {
        version.split(separator: ".").map { Int($0.trimmingCharacters(in: .whitespaces)) ?? 0 }
    }
}
