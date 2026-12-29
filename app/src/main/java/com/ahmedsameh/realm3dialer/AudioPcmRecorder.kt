package com.ahmedsameh.realm3dialer

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Low-level PCM WAV recorder designed specifically for Android 10 / MediaTek (Realme 3):
 * - Opens AudioRecord at 48 kHz mono 16-bit PCM (v1.4.0), falling back to
 *   16 kHz only when the device refuses 48 kHz; the negotiated rate is used
 *   for the WAV header and reported in the NidaaRec CFG diagnostics
 * - Supports direct line sources (VOICE_CALL / VOICE_DOWNLINK + MIC dual-track mixing)
 * - Includes optional 120 Hz high-pass filter + adaptive software AGC + soft limiter
 *   for acoustic/speakerphone capture so quiet remote speech is boosted cleanly
 * - When [disableCallEffects] is set, explicitly disables the platform AEC/NS/AGC
 *   audio effects on each capture session: in call audio mode those effects treat
 *   far-end audio played through the loudspeaker as echo of the near-end voice and
 *   cancel it, which made the other party practically absent in microphone recordings
 * - Tracks live RMS level (0f..1f) and peak amplitude for silence detection
 * - Writes a clean RIFF/WAVE header patched on stop (works on both File and SAF descriptors)
 */
class AudioPcmRecorder(
    private val context: Context,
    private val primarySource: Int,
    private val secondarySource: Int?,
    private val sampleRate: Int,
    private val enableAgc: Boolean,
    private val disableCallEffects: Boolean = false,
    private val targetFile: File?,
    private val targetUri: Uri?,
    private val targetDescriptor: ParcelFileDescriptor?,
    private val profileLabel: String = "prod",
    private val acousticMakeupGain: Boolean = false
) {
    private val running = AtomicBoolean(false)
    private var primaryRecord: AudioRecord? = null
    private var secondaryRecord: AudioRecord? = null
    private val callEffects = mutableListOf<AudioEffect>()

    /** How many platform call effects were found and explicitly disabled. */
    @Volatile var callEffectsDisabledCount: Int = 0
        private set
    private var workerThread: Thread? = null

    @Volatile var peakAmplitude: Int = 0
        private set
    @Volatile var primaryPeakAmplitude: Int = 0
        private set
    @Volatile var liveLevel: Float = 0f
        private set
    @Volatile var lastWriteBytes: Long = 0L
        private set

    /** Sample rate the HAL actually negotiated (may differ from requested). */
    @Volatile var actualSampleRate: Int = sampleRate
        private set

    /** True while the platform reports this recording client as silenced. */
    @Volatile var clientSilenced: Boolean = false
        private set

    private val zeroRunSamples = AtomicLong(0L)
    private val totalClipped = AtomicLong(0L)

    /** Seconds of consecutive exact-zero samples in the captured stream. */
    fun zeroRunSeconds(): Float {
        val rate = actualSampleRate
        return if (rate > 0) zeroRunSamples.get().toFloat() / rate else 0f
    }

    /** Platform-silenced client, or more than 3 s of exact digital zeros. */
    fun isMutedBySystem(): Boolean = clientSilenced || zeroRunSeconds() > 3f

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>) {
            val primary = primaryRecord
            val sessionId = primary?.audioSessionId ?: -1
            val mine = configs.firstOrNull { it.clientAudioSessionId == sessionId }
                ?: configs.firstOrNull()
            if (mine != null) {
                if (sessionId > 0 && mine.clientAudioSessionId == sessionId) {
                    clientSilenced = mine.isClientSilenced
                    // MediaTek HAL often attaches call effects *after* startRecording();
                    // disable them as soon as they appear in the active config.
                    if (disableCallEffects && callEffects.isEmpty() && primary != null) {
                        val effectTypes = runCatching { mine.effects.map { it.type } }.getOrDefault(emptyList())
                        if (effectTypes.isNotEmpty()) {
                            runCatching { applyConfigEffects(primary, effectTypes) }
                            callEffectsDisabledCount = callEffects.size
                        }
                    }
                }
                RecordingDiagnostics.log(RecordingDiagnostics.cfgLine(mine))
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT

        val rec1 = createAudioRecord(
            primarySource, sampleRate, channelConfig, encoding, isPrimary = true
        ) ?: return false
        val rec2 = secondarySource?.let { src ->
            createAudioRecord(
                src, actualSampleRate, channelConfig, encoding, isPrimary = false
            )
        }
        if (secondarySource != null && rec2 == null) {
            // Dual-track was requested but the secondary track did not open:
            // fail the attempt so the caller falls back honestly instead of
            // silently recording only the primary track.
            runCatching { rec1.release() }
            return false
        }
        primaryRecord = rec1
        secondaryRecord = rec2
        val shortsCount = (AudioRecord.getMinBufferSize(actualSampleRate, channelConfig, encoding)
            .coerceAtLeast(actualSampleRate / 5 * 2) / 2).coerceAtLeast(512)

        // NidaaRec diagnostics (v1.4.0): START/HW/FX/CFG at capture start.
        // Effects are gated on the platform's own active recording
        // configuration: only AEC/NS/AGC listed there are created on our
        // session and disabled; an empty list is logged as-is (FX effects=[])
        // because that is the evidence for a possible device ceiling.
        clientSilenced = false
        zeroRunSamples.set(0L)
        totalClipped.set(0L)
        RecordingDiagnostics.currentProfile = profileLabel
        RecordingDiagnostics.log(
            RecordingDiagnostics.startLine(profileLabel, primarySource, sampleRate, secondarySource)
        )
        RecordingDiagnostics.log(RecordingDiagnostics.hwLine(context, rec1))
        if (disableCallEffects) {
            applyConfigEffects(rec1)
            rec2?.let { applyConfigEffects(it) }
        } else {
            RecordingDiagnostics.log(
                "FX aecAvail=${runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)} " +
                    "nsAvail=${runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)} " +
                    "agcAvail=${runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)} " +
                    "effects=${RecordingDiagnostics.effectNames(runCatching { rec1.activeRecordingConfiguration?.effects?.map { it.type } }.getOrNull())} " +
                    "created=0 detail=disableCallEffects=false"
            )
        }
        callEffectsDisabledCount = callEffects.size
        RecordingDiagnostics.log(
            RecordingDiagnostics.cfgLine(runCatching { rec1.activeRecordingConfiguration }.getOrNull())
        )

        val outStream = try {
            when {
                targetDescriptor != null -> FileOutputStream(targetDescriptor.fileDescriptor)
                targetFile != null -> FileOutputStream(targetFile)
                else -> return releaseRecordsOnly()
            }
        } catch (_: Exception) {
            return releaseRecordsOnly()
        }

        // Write placeholder 44-byte WAV header
        try {
            outStream.write(buildWavHeader(0L, actualSampleRate, channels = 1, bitsPerSample = 16))
        } catch (_: Exception) {
            runCatching { outStream.close() }
            return releaseRecordsOnly()
        }

        running.set(true)
        peakAmplitude = 0
        primaryPeakAmplitude = 0
        liveLevel = 0f
        lastWriteBytes = 0L

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buf1 = ShortArray(shortsCount)
            val buf2 = if (rec2 != null) ShortArray(shortsCount) else null
            val outBytes = ByteArray(shortsCount * 2)
            var totalDataBytes = 0L

            // Simple 1-pole high-pass filter (~120 Hz) computed from the negotiated rate.
            var prevIn = 0f
            var prevOut = 0f
            val effectiveRate = actualSampleRate.coerceAtLeast(8_000)
            val hpAlpha = (1f / (1f + (2f * Math.PI.toFloat() * 120f / effectiveRate)))
            var agcGain = 1.0f
            val applyBoost = enableAgc || acousticMakeupGain
            val maxGain = if (enableAgc) 4.4f else 3.2f
            val minGain = if (enableAgc) 0.65f else 0.70f
            val targetRms = if (enableAgc) 3900f else 3400f

            // NidaaRec LVL/ENV/CFG(+2s) bookkeeping for this capture.
            val startedAt = SystemClock.elapsedRealtime()
            var lastLvlAt = startedAt
            var lastEnvAt = startedAt
            var cfgAt2sLogged = false
            var winSumSq = 0.0
            var winCount = 0
            var winZero = 0
            var winClipped = 0
            var winPeak = 0

            try {
                while (running.get()) {
                    val read1 = rec1.read(buf1, 0, shortsCount)
                    val read2 = if (rec2 != null && buf2 != null) {
                        rec2.read(buf2, 0, shortsCount)
                    } else 0
                    val valid1 = if (read1 > 0) read1 else 0
                    val valid2 = if (read2 > 0) read2 else 0
                    val count = maxOf(valid1, valid2)
                    if (count <= 0) {
                        if ((read1 == AudioRecord.ERROR_INVALID_OPERATION ||
                                read1 == AudioRecord.ERROR_BAD_VALUE) &&
                            (rec2 == null || read2 == AudioRecord.ERROR_INVALID_OPERATION ||
                                read2 == AudioRecord.ERROR_BAD_VALUE)
                        ) break
                        continue
                    }
                    // Measure frame peak / RMS before boosting
                    var sumSq = 0.0
                    var framePeak = 0
                    var framePrimaryPeak = 0
                    for (i in 0 until count) {
                        val s1 = if (i < valid1) buf1[i].toInt() else 0
                        val a1 = abs(s1)
                        if (a1 > framePrimaryPeak) framePrimaryPeak = a1
                        val mixed = if (buf2 != null) {
                            val s2 = if (i < valid2) buf2[i].toInt() else 0
                            mixDualTrackSample(s1, s2)
                        } else s1
                        buf1[i] = mixed.toShort()
                        winSumSq += mixed.toDouble() * mixed.toDouble()
                        winCount++
                        if (mixed == 0) {
                            winZero++
                            zeroRunSamples.incrementAndGet()
                        } else {
                            zeroRunSamples.set(0L)
                        }
                        if (abs(mixed) > winPeak) winPeak = abs(mixed)
                        val a = abs(mixed)
                        if (a > framePeak) framePeak = a
                        sumSq += mixed.toDouble() * mixed.toDouble()
                    }
                    if (framePrimaryPeak > primaryPeakAmplitude) primaryPeakAmplitude = framePrimaryPeak
                    if (framePeak > peakAmplitude) peakAmplitude = framePeak
                    val rms = sqrt(sumSq / count).toFloat()
                    liveLevel = (rms / 6000f).coerceIn(0f, 1f)

                    if (applyBoost) {
                        val desiredGain = computeTargetGain(
                            rms = rms,
                            peak = framePeak,
                            currentGain = agcGain,
                            targetRms = targetRms,
                            minGain = minGain,
                            maxGain = maxGain
                        )
                        // Fast attack prevents clipping on sudden loud near-end syllables;
                        // slow release keeps quiet far-end speakerphone speech natural.
                        val coeff = if (desiredGain < agcGain) 0.45f else 0.06f
                        agcGain = (agcGain + (desiredGain - agcGain) * coeff).coerceIn(minGain, maxGain)
                    }

                    var outIdx = 0
                    for (i in 0 until count) {
                        var sample = buf1[i].toFloat()
                        if (applyBoost) {
                            val hp = hpAlpha * (prevOut + sample - prevIn)
                            prevIn = sample
                            prevOut = hp
                            sample = softLimitSample(hp * agcGain)
                        }
                        val finalShort = sample.toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        if (abs(finalShort) >= 32760) {
                            winClipped++
                            totalClipped.incrementAndGet()
                        }
                        outBytes[outIdx++] = (finalShort and 0xFF).toByte()
                        outBytes[outIdx++] = ((finalShort shr 8) and 0xFF).toByte()
                    }
                    outStream.write(outBytes, 0, outIdx)
                    totalDataBytes += outIdx.toLong()
                    lastWriteBytes = totalDataBytes

                    val nowMs = SystemClock.elapsedRealtime()
                    if (!cfgAt2sLogged && nowMs - startedAt >= 2000L) {
                        cfgAt2sLogged = true
                        RecordingDiagnostics.log(
                            RecordingDiagnostics.cfgLine(
                                runCatching { rec1.activeRecordingConfiguration }.getOrNull()
                            )
                        )
                    }
                    if (nowMs - lastLvlAt >= 1000L) {
                        val windowRms = if (winCount > 0) sqrt(winSumSq / winCount).toFloat() else 0f
                        val windowZeroPct = if (winCount > 0) winZero * 100f / winCount else 0f
                        RecordingDiagnostics.log(
                            RecordingDiagnostics.lvlLine(
                                ((nowMs - startedAt) / 1000L).toInt(),
                                windowRms, winPeak, windowZeroPct, winClipped
                            )
                        )
                        lastLvlAt = nowMs
                        winSumSq = 0.0
                        winCount = 0
                        winZero = 0
                        winClipped = 0
                        winPeak = 0
                    }
                    if (nowMs - lastEnvAt >= 2000L) {
                        RecordingDiagnostics.log(RecordingDiagnostics.envLine(context))
                        lastEnvAt = nowMs
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { outStream.flush() }
                runCatching { outStream.close() }
                patchWavHeader(totalDataBytes)
                liveLevel = 0f
            }
        }, "NidaaPcmRecorder")
        workerThread = thread
        thread.start()
        return true
    }

    fun stop(): Boolean {
        running.set(false)
        runCatching { primaryRecord?.stop() }
        runCatching { secondaryRecord?.stop() }
        runCatching { workerThread?.join(1500L) }
        workerThread = null
        releaseRecordsOnly()
        return lastWriteBytes > 0L
    }

    private fun releaseRecordsOnly(): Boolean {
        callEffects.forEach { runCatching { it.release() } }
        callEffects.clear()
        callEffectsDisabledCount = 0
        runCatching { primaryRecord?.unregisterAudioRecordingCallback(recordingCallback) }
        runCatching { secondaryRecord?.unregisterAudioRecordingCallback(recordingCallback) }
        runCatching { primaryRecord?.release() }
        runCatching { secondaryRecord?.release() }
        primaryRecord = null
        secondaryRecord = null
        clientSilenced = false
        return false
    }

    /**
     * Disables platform AEC/NS/AGC audio effects that cancel the remote
     * caller's voice played through the loudspeaker as "echo". Uses the
     * active recording configuration list when populated; on MediaTek HALs
     * where `effects=[]` is reported before DSP effects bind, also attempts
     * to disable available AEC/NS/AGC directly on our session in production.
     */
    private fun applyConfigEffects(rec: AudioRecord, overrideTypes: List<java.util.UUID>? = null) {
        val sessionId = rec.audioSessionId
        val listedTypes = overrideTypes ?: runCatching {
            rec.activeRecordingConfiguration?.effects?.map { it.type } ?: emptyList()
        }.getOrDefault(emptyList())
        val probeDirectly = listedTypes.isEmpty() && profileLabel.startsWith("prod-")
        val details = ArrayList<String>()
        if (sessionId > 0) {
            if (AudioEffect.EFFECT_TYPE_AEC in listedTypes ||
                (probeDirectly && runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false))
            ) {
                details.add(disableOneEffect("AEC", sessionId) { sid ->
                    runCatching { AcousticEchoCanceler.create(sid) }.getOrNull()
                })
            }
            if (AudioEffect.EFFECT_TYPE_NS in listedTypes ||
                (probeDirectly && runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false))
            ) {
                details.add(disableOneEffect("NS", sessionId) { sid ->
                    runCatching { NoiseSuppressor.create(sid) }.getOrNull()
                })
            }
            if (AudioEffect.EFFECT_TYPE_AGC in listedTypes ||
                (probeDirectly && runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false))
            ) {
                details.add(disableOneEffect("AGC", sessionId) { sid ->
                    runCatching { AutomaticGainControl.create(sid) }.getOrNull()
                })
            }
        }
        RecordingDiagnostics.log(
            "FX aecAvail=${runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)} " +
                "nsAvail=${runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)} " +
                "agcAvail=${runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)} " +
                "effects=${RecordingDiagnostics.effectNames(listedTypes)} probeDirect=$probeDirectly " +
                "created=${details.size} setEnabledResults=[${details.joinToString(";")}] " +
                "disabledCount=${callEffects.size} session=$sessionId"
        )
    }

    private fun disableOneEffect(
        name: String,
        sessionId: Int,
        create: (Int) -> AudioEffect?
    ): String {
        val effect = create(sessionId)
            ?: return "$name created=false"
        val setResult = runCatching { effect.setEnabled(false) }.getOrNull()
        val enabledAfter = runCatching { effect.enabled }.getOrNull()
        val hasControl = runCatching { effect.hasControl() }.getOrNull()
        if (setResult == AudioEffect.SUCCESS || enabledAfter == false) {
            callEffects.add(effect)
        } else {
            runCatching { effect.release() }
        }
        return "$name created=true setEnabled=$setResult enabled=$enabledAfter hasControl=$hasControl"
    }

    /**
     * Opens one AudioRecord trying [requestedRate], 16 kHz (wideband voice),
     * then 8 kHz (narrowband GSM fallback), computing the buffer size cleanly
     * for each attempted rate. Returns null when every attempt fails.
     */
    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        source: Int,
        requestedRate: Int,
        channelConfig: Int,
        encoding: Int,
        isPrimary: Boolean
    ): AudioRecord? {
        val rates = listOf(requestedRate, 16_000, 8_000).distinct()
        for (rate in rates) {
            val minBuf = AudioRecord.getMinBufferSize(rate, channelConfig, encoding)
            if (minBuf <= 0) continue
            val bufferBytes = (minBuf * 2).coerceAtLeast(rate / 5 * 2) // >= ~200ms
            try {
                val rec = AudioRecord(source, rate, channelConfig, encoding, bufferBytes)
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    runCatching { rec.release() }
                    continue
                }
                if (isPrimary) {
                    actualSampleRate = runCatching { rec.format?.sampleRate }
                        .getOrNull()?.takeIf { it > 0 } ?: rate
                }
                runCatching {
                    rec.registerAudioRecordingCallback(
                        Executor { command -> Handler(Looper.getMainLooper()).post(command) },
                        recordingCallback
                    )
                }
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { rec.unregisterAudioRecordingCallback(recordingCallback) }
                    runCatching { rec.release() }
                    continue
                }
                return rec
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    private fun patchWavHeader(totalDataBytes: Long) {
        val header = buildWavHeader(totalDataBytes, actualSampleRate, channels = 1, bitsPerSample = 16)
        try {
            if (targetFile != null && targetFile.exists()) {
                RandomAccessFile(targetFile, "rw").use { raf ->
                    raf.seek(0L)
                    raf.write(header)
                }
            } else if (targetUri != null) {
                context.contentResolver.openFileDescriptor(targetUri, "rw")?.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).channel.use { ch ->
                        ch.position(0L)
                        ch.write(ByteBuffer.wrap(header))
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        internal const val LIMITER_KNEE = 24_000f
        internal const val LIMITER_CEILING = 30_000f
        internal const val DUAL_MIX_WEIGHT = 0.70f

        /**
         * Asymptotic soft-knee limiter guaranteeing output stays strictly below
         * [ceiling] (< 32767 to leave AAC-LC inter-sample headroom) with continuous
         * slope = 1.0 at [knee].
         */
        internal fun softLimitSample(
            sample: Float,
            knee: Float = LIMITER_KNEE,
            ceiling: Float = LIMITER_CEILING
        ): Float {
            val absVal = abs(sample)
            if (absVal <= knee) return sample
            val headroom = (ceiling - knee).coerceAtLeast(1f)
            val excess = absVal - knee
            val limited = knee + headroom * excess / (excess + headroom)
            return if (sample >= 0f) limited else -limited
        }

        /**
         * Dual-track sum with ~3.1 dB per-track headroom passed through the
         * asymptotic limiter so simultaneous local + remote peaks stay clean.
         */
        internal fun mixDualTrackSample(primary: Int, secondary: Int): Int {
            val sum = primary * DUAL_MIX_WEIGHT + secondary * DUAL_MIX_WEIGHT
            return softLimitSample(sum).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        }

        /**
         * Peak-aware target gain: lifts quiet far-end speakerphone voice while
         * ducking cleanly on loud near-end plosives so speech never clips.
         */
        internal fun computeTargetGain(
            rms: Float,
            peak: Int,
            currentGain: Float,
            targetRms: Float,
            minGain: Float,
            maxGain: Float
        ): Float {
            if (rms <= 140f) {
                return (currentGain * 0.92f).coerceIn(minGain, maxGain)
            }
            val rmsTarget = (targetRms / rms).coerceIn(minGain, maxGain)
            val peakCap = if (peak > 0) (LIMITER_KNEE / peak.toFloat()) else maxGain
            return minOf(rmsTarget, peakCap).coerceIn(minGain, maxGain)
        }

        private fun buildWavHeader(
            dataSize: Long,
            sampleRate: Int,
            channels: Int,
            bitsPerSample: Int
        ): ByteArray {
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val totalSize = dataSize + 36L
            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put('R'.code.toByte())
                put('I'.code.toByte())
                put('F'.code.toByte())
                put('F'.code.toByte())
                putInt(totalSize.toInt())
                put('W'.code.toByte())
                put('A'.code.toByte())
                put('V'.code.toByte())
                put('E'.code.toByte())
                put('f'.code.toByte())
                put('m'.code.toByte())
                put('t'.code.toByte())
                put(' '.code.toByte())
                putInt(16) // PCM chunk size
                putShort(1.toShort()) // PCM format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put('d'.code.toByte())
                put('a'.code.toByte())
                put('t'.code.toByte())
                put('a'.code.toByte())
                putInt(dataSize.toInt())
            }.array()
        }
    }
}
