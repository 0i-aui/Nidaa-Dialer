package com.ahmedsameh.realm3dialer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure timing/frequency logic for the synthesized dialpad sounds, kept
 * separate from Android audio so it can be unit-tested on the JVM.
 *
 * Movement clicks: one ratchet click for every [CLICK_STEP_DEG] of wheel
 * rotation, in both directions (drag and spring return), so the number of
 * clicks per digit follows the classic pull length (1 fewest, 0 most).
 *
 * Digit tones: the standard two-frequency DTMF pair per key. "+" has no
 * DTMF pair of its own; it is entered from the 0 key (long-press), so it
 * plays the 0 pair.
 */
object DialSoundLogic {
    /** Angular step between ratchet clicks while dragging / returning. */
    const val CLICK_STEP_DEG = 15.0

    /** Minimum spacing between click sounds (drops bursts on fast flicks). */
    const val CLICK_MIN_INTERVAL_MS = 12L

    /** Minimum spacing between successive digit tones. */
    const val TONE_MIN_INTERVAL_MS = 35L

    const val TONE_DURATION_MS = 130

    /** Which 15-degree bucket an angle falls in (direction independent). */
    fun clickBucket(angleDeg: Double): Int =
        floor(abs(angleDeg) / CLICK_STEP_DEG).toInt()

    /** How many click boundaries lie between two wheel angles. */
    fun clicksBetween(fromDeg: Double, toDeg: Double): Int =
        abs(clickBucket(toDeg) - clickBucket(fromDeg))

    /** Clicks heard dragging [digit] from rest to the finger stop. */
    fun clicksForDrag(digit: Char): Int =
        clicksBetween(0.0, RotaryDialGeometry.requiredRotationDeg(digit))

    /** Clicks heard while the wheel springs back from [fromDeg] to rest. */
    fun returnClicks(fromDeg: Double): Int = clicksBetween(fromDeg, 0.0)

    /** Standard DTMF frequency pair (low, high) in Hz, or null if none. */
    fun dtmfFrequencies(key: Char): Pair<Int, Int>? = when (key) {
        '1' -> 697 to 1209
        '2' -> 697 to 1336
        '3' -> 697 to 1477
        '4' -> 770 to 1209
        '5' -> 770 to 1336
        '6' -> 770 to 1477
        '7' -> 852 to 1209
        '8' -> 852 to 1336
        '9' -> 852 to 1477
        '0', '+' -> 941 to 1336
        '*' -> 941 to 1209
        '#' -> 941 to 1477
        else -> null
    }

    /** The key whose DTMF pair actually plays for an entered [key]. */
    fun toneKeyFor(key: Char): Char? = when (key) {
        '+' -> '0'
        in '0'..'9', '*', '#' -> key
        else -> null
    }
}

/**
 * Synthesized dialpad sound player: ratchet clicks and DTMF digit tones
 * generated as PCM in code (no audio files, no copied assets).
 *
 * - Lazily creates its AudioTrack on first use; a single background writer
 *   thread feeds it so touch/animation work is never blocked on audio I/O.
 * - Click playback is throttled to [DialSoundLogic.CLICK_MIN_INTERVAL_MS]
 *   so a fast flick cannot pile up queued clicks.
 * - Honors the system ringer mode: nothing plays unless the ringer is in
 *   normal (sound) mode; silent/vibrate stays completely silent.
 * - Call [release] when the owning activity is destroyed. All entry
 *   points are safe no-ops after release or on any audio failure: sound
 *   is garnish only and dialing must work without it.
 */
class DialSoundPlayer(
    context: Context,
    private val enabled: () -> Boolean = { true }
) {
    private companion object {
        const val SAMPLE_RATE = 44100
    }

    private val audioManager = context.applicationContext
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "dial-sounds").apply { isDaemon = true }
    }

    @Volatile
    private var released = false

    private var track: AudioTrack? = null
    private var lastClickAtMs = 0L
    private var lastToneAtMs = 0L

    /** Pre-generated once: a short decaying noise burst (ratchet click). */
    private val clickBuffer: ShortArray = makeClickBuffer()
    private val toneBuffers = mutableMapOf<Char, ShortArray>()

    private fun soundsAllowed(): Boolean {
        if (released) return false
        val on = try {
            enabled()
        } catch (_: Exception) {
            true
        }
        if (!on) return false
        val manager = audioManager ?: return true
        return try {
            manager.ringerMode == AudioManager.RINGER_MODE_NORMAL
        } catch (_: Exception) {
            true
        }
    }

    /** One ratchet click (drag movement or spring-return movement). */
    fun playClick() {
        if (!soundsAllowed()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastClickAtMs < DialSoundLogic.CLICK_MIN_INTERVAL_MS) return
        lastClickAtMs = now
        enqueue(clickBuffer)
    }

    /** The DTMF tone for an accepted key (digit, *, # or +). */
    fun playKeyTone(key: Char) {
        val toneKey = DialSoundLogic.toneKeyFor(key) ?: return
        if (!soundsAllowed()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastToneAtMs < DialSoundLogic.TONE_MIN_INTERVAL_MS) return
        lastToneAtMs = now
        val buffer = synchronized(toneBuffers) {
            toneBuffers.getOrPut(toneKey) { makeDtmfBuffer(toneKey) }
        }
        enqueue(buffer)
    }

    private fun enqueue(buffer: ShortArray) {
        if (released) return
        try {
            writer.execute {
                val t = ensureTrack() ?: return@execute
                try {
                    t.write(buffer, 0, buffer.size)
                } catch (_: Exception) {
                    // Sound must never break dialing.
                }
            }
        } catch (_: Exception) {
            // Executor shut down concurrently; drop the sound.
        }
    }

    private fun ensureTrack(): AudioTrack? {
        synchronized(this) {
            if (released) return null
            track?.let { existing ->
                if (existing.state == AudioTrack.STATE_INITIALIZED) return existing
                try {
                    existing.release()
                } catch (_: Exception) {
                }
                track = null
            }
            return try {
                val minBufferBytes = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val bufferBytes = maxOf(minBufferBytes * 4, 32 * 1024)
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val created = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (created.state != AudioTrack.STATE_INITIALIZED) {
                    created.release()
                    null
                } else {
                    created.play()
                    track = created
                    created
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    fun release() {
        synchronized(this) {
            if (released) return
            released = true
        }
        try {
            writer.shutdownNow()
        } catch (_: Exception) {
        }
        val current = synchronized(this) {
            val t = track
            track = null
            t
        }
        try {
            current?.stop()
        } catch (_: Exception) {
        }
        try {
            current?.release()
        } catch (_: Exception) {
        }
    }

    /** ~18 ms noise burst with exponential decay, lightly smoothed. */
    private fun makeClickBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.018).toInt().coerceAtLeast(1)
        val random = Random(20261228)
        val buffer = ShortArray(length)
        var smoothed = 0f
        for (i in 0 until length) {
            val fraction = i.toFloat() / length.toFloat()
            val envelope = (1f - fraction) * (1f - fraction)
            val noise = random.nextFloat() * 2f - 1f
            smoothed += 0.45f * (noise - smoothed)
            buffer[i] = (smoothed * envelope * 0.55f * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** Dual-sine DTMF tone with short attack/release envelope. */
    private fun makeDtmfBuffer(key: Char): ShortArray {
        val (lowHz, highHz) = DialSoundLogic.dtmfFrequencies(key) ?: return ShortArray(0)
        val length = (SAMPLE_RATE * DialSoundLogic.TONE_DURATION_MS / 1000).coerceAtLeast(1)
        val buffer = ShortArray(length)
        val attackSamples = (SAMPLE_RATE * 0.005).toInt().coerceAtLeast(1)
        val releaseSamples = (SAMPLE_RATE * 0.02).toInt().coerceAtLeast(1)
        val lowStep = 2.0 * Math.PI * lowHz / SAMPLE_RATE
        val highStep = 2.0 * Math.PI * highHz / SAMPLE_RATE
        for (i in 0 until length) {
            val envelope = minOf(
                1.0,
                i.toDouble() / attackSamples.toDouble(),
                (length - i).toDouble() / releaseSamples.toDouble()
            ).coerceIn(0.0, 1.0)
            val sample = (sin(lowStep * i.toDouble()) + sin(highStep * i.toDouble())) * 0.29
            buffer[i] = (sample * envelope * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }
}
