package ca.wilsonlam.bricks.game

import org.junit.Test

/**
 * Saved Games, the GameSync.swift way: the newer game in progress wins, the best score is
 * the best of all, stats keep the larger of everything, and a fresh install takes the
 * cloud save whole instead of overwriting it.
 */
class CloudSyncTest : Checks() {

    /** The snapshot, in memory. Reads and writes happen at once, as the real one does when it succeeds. */
    class FakeCloud(var bytes: ByteArray? = null) : CloudSaves {
        var reads = 0
        var writes = 0
        var online = true
        val save: CloudSave? get() = CloudSave.decode(bytes)
        override fun sync(merge: (CloudSave?) -> CloudSave?, done: (Boolean) -> Unit) {
            if (!online) return done(false)
            reads++
            val write = merge(CloudSave.decode(bytes))
            if (write != null) { bytes = CloudSave.encode(write); writes++ }
            done(true)
        }
    }

    class FakeSettings(val values: MutableMap<String, Boolean> = mutableMapOf()) : SyncedSettings {
        override fun export() = values.toMap()
        override fun adoptMissing(values: Map<String, Boolean>) {
            for ((k, v) in values) if (k !in this.values) this.values[k] = v
        }
    }

    /** One device: its own store, model, stats, settings and clock time. */
    inner class Device(var time: Long, val settings: FakeSettings = FakeSettings()) {
        val store = MemoryStore()
        /** The preferences Auto Backup leaves behind. */
        val marks = MemoryStore()
        val model = GameModel(store, clock, now = { time })
        val progress = PlayerProgress(store, clock, NoGames, sentStore = marks, now = { time })
        val sync = CloudSync(model, progress, settings, clock, marks)

        init {
            progress.attach(model)
            sync.attach()
        }

        fun play(lines: Int) {
            for (i in 0 until lines) {
                time += 1000
                clearLine(model, i % 10)
            }
            pump(1.0)
        }

        /** Uninstalling and reinstalling: everything local is gone. */
        fun reinstalled(at: Long) = Device(at)
    }

    @Test
    fun mergeRules() {
        val older = CloudSave(
            game = "older", savedAt = 1_000, best = 900,
            stats = PlayerStats(lines = 40, pieces = 10, days = setOf("2026-1-1"), feats = setOf("cross"), game = PlayerStats.GameStats(score = 50)),
            settings = mapOf("bricks.darkMode" to true, "bricks.sounds" to false),
        )
        val newer = CloudSave(
            game = "newer", savedAt = 2_000, best = 300,
            stats = PlayerStats(lines = 12, pieces = 70, days = setOf("2026-1-2"), feats = setOf("purist"), game = PlayerStats.GameStats(score = 80)),
            settings = mapOf("bricks.darkMode" to false),
        )
        val a = CloudSave.merge(older, newer)
        val b = CloudSave.merge(newer, older)
        check(a.game == "newer" && a.savedAt == 2_000L && b.game == "newer", "the game saved last wins, whichever side it's on")
        check(a.best == 900 && b.best == 900, "the best score is the best of both")
        check(a.stats.lines == 40 && a.stats.pieces == 70, "each counter keeps the larger")
        check(a.stats.days == setOf("2026-1-1", "2026-1-2") && a.stats.feats == setOf("cross", "purist"), "sets are joined")
        check(a.stats.game.score == 80 && b.stats.game.score == 80, "this game's stats go with the game that won")
        check(a.settings == mapOf("bricks.darkMode" to true, "bricks.sounds" to false), "this device's settings win, the rest fill in")
        check(CloudSave.merge(older, null) == older, "nothing saved yet: this device's save stands")
        check(CloudSave.merge(CloudSave(), older).game == "older", "no game here yet is older than any saved game")
        check(CloudSave.merge(older, CloudSave(best = 5000)).let { it.game == "older" && it.best == 5000 },
            "a save with no game in progress still brings its best score")

        val stats = PlayerStats(lines = 3, celebrations = setOf(1)).merged(PlayerStats(lines = 9, celebrations = setOf(4), biggestClear = 3), otherGameWins = false)
        check(stats.lines == 9 && stats.celebrations == setOf(1, 4) && stats.biggestClear == 3, "PlayerStats.merged takes the max and the union")
    }

    @Test
    fun encoding() {
        val save = CloudSave(game = "{}", savedAt = 42, best = 7, stats = PlayerStats(lines = 2), settings = mapOf("k" to true))
        check(CloudSave.decode(CloudSave.encode(save)) == save, "a save round-trips through the snapshot's bytes")
        check(CloudSave.decode(ByteArray(0)) == null && CloudSave.decode(null) == null, "an empty snapshot is nothing saved yet")
        check(CloudSave.decode("garbage".toByteArray()) == null, "a snapshot this build can't read is nothing it can use")
        check(CloudSave.decode("{\"game\":\"g\",\"savedAt\":5,\"future\":1}".toByteArray())?.game == "g", "unknown fields from a newer build are skipped")
    }

    @Test
    fun freshInstallTakesTheCloudSaveWhole() {
        // Play on one install, with Saved Games.
        val cloud = FakeCloud()
        val first = Device(time = 1_000_000, settings = FakeSettings(mutableMapOf("bricks.darkMode" to true, "bricks.floatPieces" to false)))
        first.sync.cloud = cloud
        first.model.testSetPowerUp(PowerUp.BOMB, 3)
        first.play(lines = 4)
        first.sync.syncNow()
        val saved = cloud.save
        check(saved != null && saved.game == first.model.savedGame && saved.best == first.model.best,
            "the game and best score are in the snapshot")
        check(saved?.stats == first.progress.stats && saved?.settings?.get("bricks.darkMode") == true, "and the stats and settings")

        // Uninstall, reinstall: nothing local. The first sync after sign-in adopts it all.
        val writesBefore = cloud.writes
        val again = first.reinstalled(at = 5_000_000)
        check(again.model.savedAt == 0L && again.model.score == 0, "a fresh install has no game of its own yet")
        again.sync.cloud = cloud
        again.sync.syncNow()
        check(again.model.score == first.model.score, "the game in progress comes back (score ${again.model.score} vs ${first.model.score})")
        check(again.model.board == first.model.board && again.model.tray == first.model.tray, "the board and tray come back")
        check(again.model.count(PowerUp.BOMB) == first.model.count(PowerUp.BOMB), "the power-ups come back")
        check(again.model.best == first.model.best, "the best score comes back")
        check(again.progress.stats == first.progress.stats, "the stats and achievement progress come back")
        check(again.settings.values["bricks.darkMode"] == true && again.settings.values["bricks.floatPieces"] == false, "the settings come back")
        check(cloud.writes == writesBefore, "and the empty install wrote nothing over the cloud save")
        check(cloud.save == saved, "which is exactly as it was")

        // A relaunch of the reinstalled app reads the same, from its own store now.
        val relaunched = GameModel(again.store, clock)
        check(relaunched.score == first.model.score && relaunched.best == first.model.best, "the adopted game is saved locally too")
    }

    @Test
    fun aNewLocalBoardNeverBeatsARicherSave() {
        val cloud = FakeCloud()
        val phone = Device(time = 10_000)
        phone.sync.cloud = cloud
        phone.play(lines = 6)
        phone.sync.syncNow()

        // A reinstall where a piece went down before sign-in finished: its one-piece board
        // is newer by the clock, but it's this install's first look at Saved Games, so the
        // cloud's game wins and nothing of it is lost.
        val fresh = phone.reinstalled(at = 50_000)
        placeOne(fresh.model, 5, 5)
        check(fresh.model.savedAt == 50_000L && fresh.model.score == 1, "the reinstall saved its new board")
        fresh.sync.cloud = cloud
        fresh.sync.syncNow()
        check(fresh.model.score == phone.model.score && fresh.model.board == phone.model.board, "the cloud's game comes back whole")
        check(fresh.model.best == phone.model.best, "the best score comes back")
        check(fresh.progress.stats.lines == phone.progress.stats.lines, "the lifetime stats come back")
        check(fresh.progress.stats.pieces == phone.progress.stats.pieces, "the one stray piece doesn't add to them twice")
        check(cloud.save?.game == phone.model.savedGame && cloud.save?.best == phone.model.best, "and the cloud save is untouched")

        // From then on, the usual rule: this install's next game is newer and goes up.
        fresh.time = 60_000
        placeOne(fresh.model, 0, 0)
        fresh.sync.syncNow()
        check(cloud.save?.game == fresh.model.savedGame, "after the first read, a newer local game goes up as usual")
    }

    @Test
    fun twoDevices() {
        val cloud = FakeCloud()
        val phone = Device(time = 1_000)
        val tablet = Device(time = 2_000)
        phone.sync.cloud = cloud
        tablet.sync.cloud = cloud

        phone.play(lines = 3)
        phone.sync.syncNow()
        tablet.sync.syncNow()
        check(tablet.model.score == phone.model.score, "the tablet picks up the phone's newer game")

        tablet.time = 100_000
        tablet.play(lines = 2)
        tablet.sync.syncNow()
        phone.sync.syncNow()
        check(phone.model.score == tablet.model.score && phone.model.board == tablet.model.board, "and the phone picks up the tablet's")
        check(phone.progress.stats.lines == 5, "lifetime lines count both devices' (${phone.progress.stats.lines})")

        // The phone plays offline: its newer game goes up at the next sync.
        cloud.online = false
        phone.time = 200_000
        phone.play(lines = 1)
        phone.sync.syncNow()
        check(phone.sync.lastSyncOk == false && cloud.save?.savedAt == tablet.model.savedAt, "offline, the local save stands alone")
        cloud.online = true
        phone.sync.syncNow()
        check(cloud.save?.game == phone.model.savedGame, "back online, it goes up")
        tablet.sync.syncNow()
        check(tablet.model.score == phone.model.score, "and reaches the tablet")

        // Nothing new: a sync reads but doesn't write.
        val writes = cloud.writes
        phone.sync.syncNow()
        check(cloud.writes == writes, "a sync with nothing new writes nothing")
    }

    @Test
    fun whenItSaves() {
        val cloud = FakeCloud()
        val d = Device(time = 1_000)
        d.sync.cloud = cloud
        d.sync.syncNow()
        val reads = cloud.reads
        d.time += 1000
        clearLine(d.model, 0)
        d.time += 1000
        clearLine(d.model, 1)
        check(cloud.reads == reads, "moves don't write at once")
        pump(CloudSync.SAVE_DELAY_MS / 1000.0 + 1)
        check(cloud.reads == reads + 1 && cloud.save?.game == d.model.savedGame, "they go up together a few seconds later")

        // Game over goes up straight away.
        for (r in 0 until 10) for (c in 0 until 10) d.model.testSetCell(r, c, 0)
        d.model.testSetPowerUp(PowerUp.SHUFFLE, 1)
        d.model.tapPowerUp(PowerUp.SHUFFLE)
        check(d.model.isGameOver && cloud.save?.game == d.model.savedGame, "a lost game is saved to the cloud at once")

        // Signed out: nothing is read or written, and the game carries on locally.
        d.sync.cloud = null
        val r = cloud.reads
        d.model.newGame()
        pump(10.0)
        d.sync.syncNow()
        check(cloud.reads == r, "signed out, Saved Games isn't touched")
        check(d.model.savedGame != null && !d.model.isGameOver, "and the local save carries on")
    }

    @Test
    fun adoptRules() {
        // GameModel.adopt, as tests/main.swift checks it for iPhone and Apple Watch.
        val phoneStore = MemoryStore()
        val phone = GameModel(phoneStore, clock, now = { 5_000 })
        phone.newGame()
        phone.testSetTray(tray(piece(bar(3)), null, null))
        phone.place(0, 4, 0)
        pump(0.3)
        val phoneSave = phone.savedGame!!
        val watch = GameModel(MemoryStore(), clock, now = { 6_000 })
        watch.newGame()
        check(!watch.adopt(phoneSave, 1_000, 0), "an older game from the other device is ignored")
        check(watch.score == 0, "ignoring it leaves this game alone")
        check(watch.adopt(phoneSave, 60_000, 0), "a newer game from the other device is taken over")
        check(watch.score == phone.score && watch.testCell(4, 1).isFilled, "the board and score carry over")
        check(!watch.adopt("not a game", 120_000, 0), "a garbled game from the other device is ignored")
        check(!watch.adopt("", 0, 4321) && watch.best == 4321, "a better best score is kept even when the game isn't")
    }

    @Test
    fun conflictsNeverOverwriteWhatCantBeRead() {
        val older = CloudSave(game = "old", savedAt = 100, best = 50)
        val newer = CloudSave(game = "new", savedAt = 200, best = 80)

        check(CloudSave.resolve(null, true, newer, false) == CloudSave.Resolution.KeepMine,
            "a server version this build can't read is kept, not overwritten by the readable one")
        check(CloudSave.resolve(older, false, null, true) == CloudSave.Resolution.KeepTheirs,
            "...and so is a conflicting version it can't read")
        check(CloudSave.resolve(null, true, null, true) == CloudSave.Resolution.KeepMine,
            "two unreadable versions: the server's stays")
        check(CloudSave.resolve(null, false, null, false) == CloudSave.Resolution.KeepMine,
            "two empty versions: nothing to write")

        val merged = CloudSave.resolve(older, false, newer, false)
        check(merged is CloudSave.Resolution.Write && merged.save.game == "new" && merged.save.best == 80,
            "two readable versions merge: the newer game, the better best ($merged)")
        val fromEmpty = CloudSave.resolve(null, false, older, false)
        check(fromEmpty is CloudSave.Resolution.Write && fromEmpty.save.game == "old",
            "an empty server version takes the other one ($fromEmpty)")
    }
}
