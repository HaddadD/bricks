package ca.wilsonlam.bricks.game

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The 1000-point milestone sound, the one effect with no recording behind it. Rendered
 * from notes at playback time, exactly as Sound.swift does: pure arithmetic, so the JVM
 * tests can look at the waveform.
 */
object Tone {
    const val SAMPLE_RATE = 44100.0

    /** One note: where it starts, how long it rings, and how loud. */
    data class Note(val freq: Double, val at: Double, val length: Double, val gain: Double, val bendTo: Double? = null)

    /** An arpeggio landing on a held chord. */
    fun milestoneNotes(): List<Note> {
        val notes = listOf(523.25, 659.25, 783.99, 1046.50, 1318.51).mapIndexed { i, freq ->
            Note(freq, at = i * 0.07, length = 0.6, gain = 0.45)
        }.toMutableList()
        for (freq in listOf(523.25, 659.25, 783.99)) notes.add(Note(freq, at = 0.35, length = 1.2, gain = 0.3))
        return notes
    }

    fun milestoneSamples(): FloatArray = render(milestoneNotes())

    /** Turns a list of notes into mono samples. */
    fun render(notes: List<Note>): FloatArray {
        val span = notes.maxOfOrNull { it.at + it.length } ?: return FloatArray(0)
        if (span <= 0) return FloatArray(0)
        val out = FloatArray(((span + 0.05) * SAMPLE_RATE).toInt())

        for (note in notes) {
            val first = (note.at * SAMPLE_RATE).toInt()
            val count = (note.length * SAMPLE_RATE).toInt()
            val decay = note.length * 0.38
            val landing = note.bendTo ?: note.freq
            var phase = 0.0
            for (i in 0 until count) {
                val index = first + i
                if (index >= out.size) break
                val t = i / SAMPLE_RATE
                val freq = note.freq + (landing - note.freq) * (t / note.length)
                phase += 2 * PI * freq / SAMPLE_RATE
                // Fast attack, exponential tail: a struck bar rather than a beep.
                val envelope = min(1.0, t / 0.006) * exp(-t / decay)
                val wave = sin(phase) + 0.22 * sin(phase * 2) + 0.08 * sin(phase * 3)
                out[index] += (wave * envelope * note.gain * 0.3).toFloat()
            }
        }
        return out
    }
}
