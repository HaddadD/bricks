package ca.wilsonlam.bricks.game

import org.junit.Test
import java.io.File

/** Saving and resuming, the events the model reports, and the sounds it carries. */
class PersistenceTest : Checks() {

    @Test
    fun roundTrip() {
        // Each GameModel reads/writes the same store, so a second instance stands in for
        // relaunching the app.
        val p1 = model()
        p1.newGame()
        p1.testSetTray(tray(piece(bar(4)), piece(bar(2)), null))
        p1.place(0, 6, 2)
        pump(0.3)
        p1.testSetPowerUp(PowerUp.BOMB, 4)
        p1.testSetCell(1, 1, null, gift = true)
        p1.place(1, 8, 0)   // a real move, which is what triggers a save
        pump(0.3)
        val savedScore = p1.score

        val p2 = model()             // simulates a relaunch
        check(p2.score == savedScore, "score survives a relaunch (${p2.score} vs $savedScore)")
        check((2..5).all { p2.testCell(6, it).isFilled }, "placed bricks survive a relaunch")
        check(p2.testCell(6, 2).colorIndex == p1.testCell(6, 2).colorIndex, "in their colours")
        check(p2.testCell(1, 1).hasGift, "an unclaimed gift survives a relaunch")
        check(p2.testCell(1, 1).giftMovesLeft == p1.testCell(1, 1).giftMovesLeft, "with its countdown")
        check(p2.count(PowerUp.BOMB) == 4, "power-up counts survive a relaunch (got ${p2.count(PowerUp.BOMB)})")
        check(p2.tray.filterNotNull().size == p1.tray.filterNotNull().size, "the tray survives a relaunch")
        check(p2.tray == p1.tray, "the very same pieces, in the same slots")
        check(p2.milestoneScore == p1.milestoneScore, "the milestone state survives a relaunch")
        check(p2.best == p1.best, "the best score survives a relaunch")

        val p3 = model()
        p3.newGame()
        val p4 = model()
        check(p4.score == 0 && !p4.testCell(6, 2).isFilled, "New game clears the saved run")
        check(p4.best == p1.best, "but not the best score")
    }

    @Test
    fun milestoneAndGameOverSurvive() {
        val m = fresh()
        m.testSetScore(999)
        placeOne(m, 0, 0)
        val theme = m.milestoneTheme
        val relaunched = model()
        check(relaunched.milestoneScore == 1000 && relaunched.milestoneTheme == theme, "a celebration survives a relaunch")

        val lost = fresh()
        for (r in 0 until 10) for (c in 0 until 10) lost.testSetCell(r, c, 0)
        lost.testSetPowerUp(PowerUp.SHUFFLE, 1)
        lost.tapPowerUp(PowerUp.SHUFFLE)
        check(lost.isGameOver && model().isGameOver, "a lost game is still lost after a relaunch")
    }

    @Test
    fun badSaves() {
        // A save from an older build must not wedge the app.
        store.putString(GameModel.SAVE_KEY, "not a game")
        val p5 = model()
        check(p5.score == 0 && p5.tray.filterNotNull().size == 3, "a corrupt save falls back to a fresh game")

        store.putString(GameModel.SAVE_KEY, """{"board":[],"tray":[null,null,null],"score":5,"powerUps":{},"giftThreshold":300,"pendingGift":false,"isGameOver":false}""")
        check(model().score == 0, "a save with the wrong board size is ignored")

        // Power-ups above the cap are clamped, and unknown ones are dropped.
        val m = fresh()
        val save = m.savedGame!!.replace("\"bomb\":0", "\"bomb\":9").replace("\"undo\":0", "\"undo\":2,\"laser\":3")
        store.putString(GameModel.SAVE_KEY, save)
        val back = model()
        check(back.count(PowerUp.BOMB) == PowerUp.MAX_PER_TYPE, "a count above the cap comes back at the cap")
        check(back.count(PowerUp.UNDO) == 2, "known counts come back as saved")

        // An older save without a combo field starts the streak at zero.
        val old = fresh().savedGame!!.replace(Regex(",\"combo\":\\d+"), "")
        store.putString(GameModel.SAVE_KEY, old)
        check(model().combo == 0, "a save from before combos reads as no streak")
    }

    /**
     * The Christmas theme is gone, but a game saved by 1.2 (or synced from a device still
     * on it) can hold its two extra colours, which are past the end of the palette.
     */
    @Test
    fun christmasColoursInAnOldSave() {
        val old = fresh()
        old.testSetCell(7, 7, 9)
        old.testSetCell(7, 8, 10, gift = true)
        old.testSetCell(2, 2, 6)
        placeOne(old, 0, 0)     // saves the game
        val back = model()
        check(Palette.blocks.size == 9 && Palette.blockShades.size == 9, "the palette is the nine pastels")
        check(back.testCell(7, 7).colorIndex == Palette.rainbowIndex(7, 7) && back.testCell(7, 8).colorIndex == Palette.rainbowIndex(7, 8),
            "red and green bricks come back as pastel bands")
        check(back.testCell(7, 8).hasGift, "a gift under one of them is kept")
        check(back.testCell(2, 2).colorIndex == 6, "every other brick keeps its colour")
    }

    @Test
    fun events() {
        // GameModel reports what happened, in order.
        val em = model()
        em.newGame()
        val heard = ArrayList<GameEvent>()
        em.onEvent = { heard.add(it) }
        for (c in 0 until 9) em.testSetCell(0, c, 1)
        em.testSetTray(tray(piece(bar(1)), piece(bar(1)), null))
        em.place(0, 0, 9)
        pump()
        check(heard.firstOrNull() == GameEvent.Placed(0), "placing reports the piece's family")
        check(heard.contains(GameEvent.Cleared(rows = 1, cols = 0, gifts = 0, filled = 10, emptied = true, points = 11)),
            "a clear reports its lines, the squares filled and the emptied board ($heard)")
        check(heard.contains(GameEvent.Score(11)), "the turn reports the score")
        heard.clear()
        em.place(1, 5, 5)
        pump()
        check(heard.take(2) == listOf(GameEvent.Placed(0), GameEvent.Missed), "a piece that clears nothing reports a miss")
    }

    @Test
    fun soundFiles() {
        // The four recorded effects ship in res/raw. A missing clip is silent at runtime
        // rather than loud, so check the files are there and really are MP3s.
        val names = listOf("clear_line", "pop", "powerup", "losing")
        for (name in names) {
            val file = File("src/main/res/raw/$name.mp3")
            check(file.exists() && file.length() > 1024, "$name.mp3 is in res/raw and has audio in it")
            if (!file.exists()) continue
            val head = file.readBytes().take(3).map { it.toInt() and 0xFF }
            val isMP3 = head == listOf(0x49, 0x44, 0x33) || (head[0] == 0xFF && (head[1] and 0xE0) == 0xE0)
            check(isMP3, "$name.mp3 really is an MP3")
            val original = File("../../BRICKS/Sounds").listFiles()?.firstOrNull { it.length() == file.length() }
            check(original != null && original.readBytes().contentEquals(file.readBytes()),
                "$name.mp3 is the same recording as the iPhone app's")
        }
    }

    /** Normalised magnitude of frequency `freq` in a slice of the waveform. */
    private fun tone(samples: FloatArray, freq: Double, from: Double, to: Double): Double {
        val rate = Tone.SAMPLE_RATE
        val first = maxOf(0, (from * rate).toInt())
        val last = minOf(samples.size, (to * rate).toInt())
        if (last <= first) return 0.0
        var re = 0.0
        var im = 0.0
        for (i in first until last) {
            val t = i / rate
            re += samples[i] * kotlin.math.cos(2 * Math.PI * freq * t)
            im += samples[i] * kotlin.math.sin(2 * Math.PI * freq * t)
        }
        return kotlin.math.sqrt(re * re + im * im) / (last - first)
    }

    @Test
    fun milestoneTone() {
        val party = Tone.milestoneSamples()
        val peak = party.maxOf { kotlin.math.abs(it) }
        check(peak > 0.05f, "the milestone renders an audible waveform (peak $peak)")
        check(peak < 1.0f, "the milestone stays inside full scale, so nothing clips (peak $peak)")
        check(tone(party, 1318.51, 0.25, 0.5) > 10 * tone(party, 1400.0, 0.25, 0.5),
            "the fanfare reaches E6 rather than drifting off the scale")
        // 600 Hz sits between the chord's C5 and E5 and is a harmonic of neither.
        check(tone(party, 523.25, 0.9, 1.4) > 5 * tone(party, 600.0, 0.9, 1.4), "and settles onto the held chord's root")
    }
}
