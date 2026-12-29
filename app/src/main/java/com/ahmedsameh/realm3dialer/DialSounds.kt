package com.ahmedsameh.realm3dialer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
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
    const val CLICK_MIN_INTERVAL_MS = 16L

    /** Minimum spacing between successive digit tones. */
    const val TONE_MIN_INTERVAL_MS = 35L

    const val TONE_DURATION_MS = 115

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
 * Low-latency synthesized dialpad sound player backed by [SoundPool].
 *
 * Pre-generates tiny mono 16-bit PCM WAV samples into `cacheDir/dial_sfx`
 * once on a background thread (no bundled audio assets, no INTERNET, zero
 * blocking on the UI thread). Using SoundPool eliminates the large
 * AudioTrack MODE_STREAM buffer lag so every rotary ratchet tick, stop
 * thud, and spring-return pulse click stays tightly locked to the wheel
 * movement on Android 10 / Realme 3 hardware.
 */
class DialSoundPlayer(
    context: Context,
    private val enabled: () -> Boolean = { true }
) {
    private companion object {
        const val SAMPLE_RATE = 22050
        const val SFX_DIR_NAME = "dial_sfx_v4"
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val initExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "dial-sounds-init").apply { isDaemon = true }
    }

    @Volatile
    private var released = false

    @Volatile
    private var initialized = false

    private var soundPool: SoundPool? = null
    private val loadedIds = HashSet<Int>()

    private var clickSoundId = 0
    private var returnTickSoundId = 0
    private var returnLoopSoundId = 0
    private var releaseSoundId = 0
    private var stopThudSoundId = 0
    private var restClackSoundId = 0
    private var callClickSoundId = 0
    private val toneSoundIds = HashMap<Char, Int>()

    @Volatile
    private var returnLoopStreamId = 0
    private var lastLoopRate = -1f
    private var lastLoopVol = -1f

    private var lastClickAtMs = 0L
    private var lastReturnAtMs = 0L
    private var lastReleaseAtMs = 0L
    private var lastStopAtMs = 0L
    private var lastRestAtMs = 0L
    private var lastToneAtMs = 0L

    /** Prepares SoundPool and synthesizes tiny WAV clips asynchronously. */
    fun warmup() {
        if (released || initialized) return
        synchronized(this) {
            if (released || initialized) return
            initialized = true
        }
        try {
            initExecutor.execute {
                initSoundPool()
            }
        } catch (_: Exception) {
            // Audio is garnish only.
        }
    }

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

    /**
     * Crisp mechanical ratchet tick while dragging forward.
     * [speedRatio] in `0f..1f` subtly raises pitch & volume on brisk drags.
     */
    fun playClick(speedRatio: Float = 0.45f) {
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastClickAtMs < DialSoundLogic.CLICK_MIN_INTERVAL_MS) return
        lastClickAtMs = now
        val s = speedRatio.coerceIn(0f, 1f)
        val vol = 0.64f + s * 0.24f
        val rate = 0.94f + s * 0.16f
        playSample(clickSoundId, leftVol = vol, rightVol = vol, rate = rate, priority = 2)
    }

    /**
     * Crisp mechanical escapement pulse click while the governor springs the
     * wheel back. [progress] in `0f..1f` (1f at start of return, 0f at rest)
     * adds organic spring-tension pitch variation while keeping ticks clear.
     */
    fun playReturnTick(progress: Float = 0.5f, speedRatio: Float = 0.75f) {
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastReturnAtMs < DialSoundLogic.CLICK_MIN_INTERVAL_MS) return
        lastReturnAtMs = now
        val p = progress.coerceIn(0f, 1f)
        val s = speedRatio.coerceIn(0f, 1f)
        val rate = 0.90f + p * 0.22f + (s - 0.5f) * 0.08f
        val vol = 0.76f + s * 0.22f
        playSample(returnTickSoundId, leftVol = vol, rightVol = vol, rate = rate.coerceIn(0.84f, 1.28f), priority = 3)
    }

    /**
     * Starts the seamless real rotary return-spin loop extracted from the
     * user's reference recording. Must be paired with [stopReturnLoop] on
     * rest-stop contact, mid-spin catch, mode switch, or detach.
     */
    fun startReturnLoop(speedRatio: Float = 0.85f) {
        stopReturnLoop()
        if (!soundsAllowed()) return
        warmup()
        val soundId = returnLoopSoundId
        val pool = soundPool ?: return
        if (soundId == 0) return
        val ready = synchronized(loadedIds) { loadedIds.contains(soundId) }
        if (!ready) return
        val s = speedRatio.coerceIn(0f, 1f)
        val vol = (0.86f + s * 0.14f).coerceIn(0f, 1f)
        val rate = (0.94f + s * 0.10f).coerceIn(0.86f, 1.18f)
        try {
            val stream = pool.play(soundId, vol, vol, 4, -1, rate)
            if (stream != 0) {
                returnLoopStreamId = stream
                lastLoopRate = rate
                lastLoopVol = vol
            }
        } catch (_: Exception) {
            returnLoopStreamId = 0
        }
    }

    /** Tracks wheel speed/tension dynamically while the reference return loop plays. */
    fun updateReturnLoop(progress: Float, speedRatio: Float) {
        val stream = returnLoopStreamId
        if (stream == 0 || released) return
        val pool = soundPool ?: return
        val p = progress.coerceIn(0f, 1f)
        val s = speedRatio.coerceIn(0f, 1f)
        val rate = (0.90f + s * 0.14f + p * 0.04f).coerceIn(0.86f, 1.18f)
        val vol = (0.82f + s * 0.18f).coerceIn(0f, 1f)
        if (abs(rate - lastLoopRate) < 0.025f && abs(vol - lastLoopVol) < 0.03f) return
        lastLoopRate = rate
        lastLoopVol = vol
        try {
            pool.setRate(stream, rate)
            pool.setVolume(stream, vol, vol)
        } catch (_: Exception) {
        }
    }

    /** Immediately stops the looped return-spin sound (never leaks past rest). */
    fun stopReturnLoop() {
        val stream = returnLoopStreamId
        if (stream == 0) return
        returnLoopStreamId = 0
        lastLoopRate = -1f
        lastLoopVol = -1f
        try {
            soundPool?.stop(stream)
        } catch (_: Exception) {
        }
    }

    /** True while the seamless reference return loop is actively playing. */
    fun isReturnLoopPlaying(): Boolean = returnLoopStreamId != 0

    /** Crisp mechanical pawl-release kick the instant the finger lifts off. */
    fun playSpringRelease(progress: Float = 0.8f) {
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastReleaseAtMs < 50L) return
        lastReleaseAtMs = now
        val p = progress.coerceIn(0.2f, 1f)
        val vol = 0.72f + p * 0.24f
        val rate = 0.92f + p * 0.14f
        playSample(releaseSoundId, leftVol = vol, rightVol = vol, rate = rate, priority = 3)
    }

    /** Solid metallic finger-stop clack when a dragged hole reaches the stop. */
    fun playStopThud(intensity: Float = 0.9f) {
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastStopAtMs < 60L) return
        lastStopAtMs = now
        val k = intensity.coerceIn(0.35f, 1f)
        val vol = 0.76f + k * 0.22f
        val rate = 0.94f + k * 0.12f
        playSample(stopThudSoundId, leftVol = vol, rightVol = vol, rate = rate, priority = 3)
    }

    /** Resonant metallic latch settle clack when the returning wheel hits rest (0 deg). */
    fun playRestClack(intensity: Float = 0.75f) {
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastRestAtMs < 50L) return
        lastRestAtMs = now
        val k = intensity.coerceIn(0.25f, 1f)
        val vol = 0.72f + k * 0.26f
        val rate = 0.95f + k * 0.10f
        playSample(restClackSoundId, leftVol = vol, rightVol = vol, rate = rate, priority = 4)
    }

    /** Crisp tactile switch click + warm chime when pressing the center Call disc. */
    fun playCallButtonClick() {
        if (!soundsAllowed()) return
        warmup()
        playSample(callClickSoundId, leftVol = 0.88f, rightVol = 0.88f, rate = 1.0f, priority = 3)
    }

    /** Dual-sine DTMF tone for an accepted key (digit, *, # or +). */
    fun playKeyTone(key: Char) {
        val toneKey = DialSoundLogic.toneKeyFor(key) ?: return
        if (!soundsAllowed()) return
        warmup()
        val now = SystemClock.uptimeMillis()
        if (now - lastToneAtMs < DialSoundLogic.TONE_MIN_INTERVAL_MS) return
        lastToneAtMs = now
        val id = synchronized(toneSoundIds) { toneSoundIds[toneKey] ?: 0 }
        playSample(id, leftVol = 0.55f, rightVol = 0.55f, rate = 1.0f, priority = 1)
    }

    private fun playSample(
        soundId: Int,
        leftVol: Float,
        rightVol: Float,
        rate: Float,
        priority: Int
    ) {
        if (soundId == 0 || released) return
        val pool = soundPool ?: return
        val ready = synchronized(loadedIds) { loadedIds.contains(soundId) }
        if (!ready) return
        try {
            pool.play(soundId, leftVol, rightVol, priority, 0, rate)
        } catch (_: Exception) {
            // Sound must never break dialing.
        }
    }

    private fun initSoundPool() {
        if (released) return
        try {
            val dir = File(appContext.cacheDir, SFX_DIR_NAME).apply { mkdirs() }

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val pool = SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(attrs)
                .build()
            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    synchronized(loadedIds) { loadedIds.add(sampleId) }
                }
            }

            synchronized(this) {
                if (released) {
                    pool.release()
                    return
                }
                soundPool = pool
            }

            // Load authentic reference rotary samples directly from res/raw
            returnLoopSoundId = loadRaw(pool, R.raw.rotary_return_loop)
            clickSoundId = loadRaw(pool, R.raw.rotary_tick)
                .takeIf { it != 0 }
                ?: loadWav(pool, File(dir, "click_fwd.wav")) { makeForwardClickBuffer() }
            returnTickSoundId = clickSoundId
            releaseSoundId = loadRaw(pool, R.raw.rotary_clack)
                .takeIf { it != 0 }
                ?: loadWav(pool, File(dir, "spring_rel.wav")) { makeSpringReleaseBuffer() }
            stopThudSoundId = releaseSoundId
            restClackSoundId = releaseSoundId
            callClickSoundId = loadWav(pool, File(dir, "call_btn.wav")) { makeCallClickBuffer() }

            val keys = listOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '#')
            for (k in keys) {
                val safeName = when (k) {
                    '*' -> "star"
                    '#' -> "hash"
                    else -> k.toString()
                }
                val id = loadWav(pool, File(dir, "dtmf_$safeName.wav")) { makeDtmfBuffer(k) }
                synchronized(toneSoundIds) { toneSoundIds[k] = id }
            }
        } catch (_: Exception) {
            // Leave soundPool null; calls stay safe no-ops.
        }
    }

    private fun loadRaw(pool: SoundPool, resId: Int): Int {
        if (released) return 0
        return try {
            pool.load(appContext, resId, 1)
        } catch (_: Exception) {
            0
        }
    }

    private fun loadWav(pool: SoundPool, file: File, generator: () -> ShortArray): Int {
        if (released) return 0
        if (!file.exists() || file.length() <= 44L) {
            val pcm = generator()
            writeWav(file, pcm, SAMPLE_RATE)
        }
        return if (released) 0 else pool.load(file.absolutePath, 1)
    }

    private fun writeWav(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // AudioFormat PCM
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2) // byte rate
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val body = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in pcm) body.putShort(sample)

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(body.array())
        }
    }

    fun release() {
        stopReturnLoop()
        val pool: SoundPool?
        synchronized(this) {
            if (released) return
            released = true
            pool = soundPool
            soundPool = null
        }
        try {
            initExecutor.shutdownNow()
        } catch (_: Exception) {
        }
        synchronized(loadedIds) { loadedIds.clear() }
        synchronized(toneSoundIds) { toneSoundIds.clear() }
        try {
            pool?.release()
        } catch (_: Exception) {
        }
    }

    /** ~15ms mechanical winding ratchet click (sharp pawl snap + woody body). */
    private fun makeForwardClickBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.015).toInt().coerceAtLeast(1)
        val random = Random(20261228)
        val buffer = ShortArray(length)
        var lp = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val snap = exp(-t * 420.0)
            val noise = (random.nextDouble() * 2.0 - 1.0)
            lp += 0.55 * (noise - lp)
            val body = sin(2.0 * Math.PI * 1650.0 * t) * exp(-t * 360.0) * 0.45 +
                sin(2.0 * Math.PI * 620.0 * t) * exp(-t * 280.0) * 0.35
            val sample = (lp * snap * 0.72 + body * 0.55) * 0.85
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** ~17ms punchy vintage rotary escapement tick during spring return. */
    private fun makeReturnTickBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.017).toInt().coerceAtLeast(1)
        val random = Random(991177)
        val buffer = ShortArray(length)
        var lp = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val snap = exp(-t * 420.0)
            val noise = (random.nextDouble() * 2.0 - 1.0)
            lp += 0.58 * (noise - lp)
            val ping = sin(2.0 * Math.PI * 2280.0 * t) * exp(-t * 380.0) * 0.44 +
                sin(2.0 * Math.PI * 1120.0 * t) * exp(-t * 310.0) * 0.40 +
                sin(2.0 * Math.PI * 510.0 * t) * exp(-t * 250.0) * 0.28
            val sample = (lp * snap * 0.65 + ping * 0.68) * 0.90
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** ~20ms crisp spring-pawl release snap played when finger lifts off the wheel. */
    private fun makeSpringReleaseBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.020).toInt().coerceAtLeast(1)
        val random = Random(551239)
        val buffer = ShortArray(length)
        var lp = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val noise = random.nextDouble() * 2.0 - 1.0
            lp += 0.48 * (noise - lp)
            val springTwang = sin(2.0 * Math.PI * (640.0 + 420.0 * (1.0 - exp(-t * 90.0))) * t) *
                exp(-t * 220.0) * 0.52
            val pawlSnap = lp * exp(-t * 390.0) * 0.58
            val sample = (springTwang + pawlSnap) * 0.88
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** ~32ms dull metallic finger-stop clack when the wheel hits STOP_DEG. */
    private fun makeStopThudBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.032).toInt().coerceAtLeast(1)
        val random = Random(441122)
        val buffer = ShortArray(length)
        var lp = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val noise = random.nextDouble() * 2.0 - 1.0
            lp += 0.30 * (noise - lp)
            val lowThud = sin(2.0 * Math.PI * 210.0 * t) * exp(-t * 145.0) * 0.65
            val midMetal = sin(2.0 * Math.PI * 760.0 * t) * exp(-t * 260.0) * 0.35
            val clack = lp * exp(-t * 320.0) * 0.45
            val sample = (lowThud + midMetal + clack) * 0.90
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** ~28ms resonant brass latch settle clack when the wheel returns to rest (0 deg). */
    private fun makeRestClackBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.028).toInt().coerceAtLeast(1)
        val random = Random(773355)
        val buffer = ShortArray(length)
        var lp = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val noise = random.nextDouble() * 2.0 - 1.0
            lp += 0.38 * (noise - lp)
            val body = sin(2.0 * Math.PI * 280.0 * t) * exp(-t * 155.0) * 0.65 +
                sin(2.0 * Math.PI * 980.0 * t) * exp(-t * 280.0) * 0.38 +
                sin(2.0 * Math.PI * 1920.0 * t) * exp(-t * 420.0) * 0.20
            val snap = lp * exp(-t * 380.0) * 0.48
            val sample = (body + snap) * 0.92
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }

    /** ~55ms crisp vintage mechanical hook-button click + warm tone for Call disc. */
    private fun makeCallClickBuffer(): ShortArray {
        val length = (SAMPLE_RATE * 0.055).toInt().coerceAtLeast(1)
        val buffer = ShortArray(length)
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = (i.toDouble() / (SAMPLE_RATE * 0.002)).coerceIn(0.0, 1.0)
            val env = attack * exp(-t * 58.0)
            val chime = sin(2.0 * Math.PI * 880.0 * t) * 0.45 +
                sin(2.0 * Math.PI * 1320.0 * t) * 0.32
            val click = sin(2.0 * Math.PI * 290.0 * t) * exp(-t * 260.0) * 0.45
            val sample = (chime * env + click) * 0.72
            buffer[i] = (sample * Short.MAX_VALUE).toInt()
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
            val sample = (sin(lowStep * i.toDouble()) + sin(highStep * i.toDouble())) * 0.28
            buffer[i] = (sample * envelope * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return buffer
    }
}
