package ca.wilsonlam.bricks

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import ca.wilsonlam.bricks.game.GameEffects
import ca.wilsonlam.bricks.game.Tone

/**
 * The game's sounds and haptics. Port of Sound.swift and `Haptics` in GameModel.swift.
 *
 * The four recorded clips play through a SoundPool and the milestone fanfare is rendered
 * from notes into an AudioTrack. Neither asks for audio focus, so the game never pauses
 * or ducks whatever the player is listening to — the Android side of iOS's `.ambient`
 * session with `.mixWithOthers`.
 */
class Effects(context: Context) : GameEffects {

    /** Mirrors the Sounds setting; every sound below is a no-op when it is off. */
    var soundsEnabled = true
    /** Mirrors the Vibrations setting. */
    var hapticsEnabled = true

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val pool = SoundPool.Builder().setMaxStreams(6).setAudioAttributes(attributes).build()
    private val clips = mapOf(
        Clip.LINE_CLEAR to pool.load(context, R.raw.clear_line, 1),
        Clip.PLACE to pool.load(context, R.raw.pop, 1),
        Clip.POWER_UP to pool.load(context, R.raw.powerup, 1),
        Clip.GAME_OVER to pool.load(context, R.raw.losing, 1),
    )
    /** The stream each clip last started, so playing it again restarts rather than piles up. */
    private val streams = HashMap<Clip, Int>()

    /** Rendering the fanfare takes a moment, so it happens off the main thread. */
    private val audioThread = HandlerThread("bricks.sound").also { it.start() }
    private val audio = Handler(audioThread.looper)

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /** Whether this device can vibrate at all; Settings hides Vibrations where it can't. */
    val hapticsSupported: Boolean get() = vibrator?.hasVibrator() == true

    private enum class Clip { LINE_CLEAR, PLACE, POWER_UP, GAME_OVER }

    private fun play(clip: Clip) {
        if (!soundsEnabled) return
        val id = clips[clip] ?: return
        audio.post {
            // Playing a clip that is already playing restarts it rather than layering a
            // second copy: hurrying through a deal is a run of pops, not a pile-up.
            streams[clip]?.let { pool.stop(it) }
            streams[clip] = pool.play(id, 1f, 1f, 1, 0, 1f)
        }
    }

    override fun lineClear() = play(Clip.LINE_CLEAR)
    override fun place() = play(Clip.PLACE)
    override fun powerUp() = play(Clip.POWER_UP)
    override fun gameOver() = play(Clip.GAME_OVER)

    /** Every 1000 points. The only effect with no recording behind it. */
    override fun milestone() {
        if (!soundsEnabled) return
        audio.post {
            val samples = Tone.milestoneSamples()
            val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Tone.SAMPLE_RATE.toInt())
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            audio.postDelayed({ track.release() }, (samples.size * 1000L / Tone.SAMPLE_RATE.toLong()) + 300)
        }
    }

    // MARK: - Haptics

    private fun vibrate(predefined: Int, fallbackMillis: Long, amplitude: Int) {
        if (!hapticsEnabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = if (Build.VERSION.SDK_INT >= 29) {
            VibrationEffect.createPredefined(predefined)
        } else {
            VibrationEffect.createOneShot(fallbackMillis, amplitude)
        }
        v.vibrate(effect)
    }

    /** A light tap: placing a piece, aiming, turning the tray. */
    override fun hapticTap() = vibrate(VibrationEffect.EFFECT_TICK, 10, 80)

    /** A line going: heavier for more than one. */
    override fun hapticClear(lines: Int) =
        if (lines > 1) vibrate(VibrationEffect.EFFECT_HEAVY_CLICK, 30, 255) else vibrate(VibrationEffect.EFFECT_CLICK, 20, 180)

    /** A reward: a gift won, a milestone passed. */
    override fun hapticReward() = vibrate(VibrationEffect.EFFECT_DOUBLE_CLICK, 40, 200)

    /** Switching Sounds on plays the clear sound, so you hear what you just turned on. */
    fun previewSound() = play(Clip.LINE_CLEAR)
}
