package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioCalibrationTest {

    @Test
    fun softLimiterPassesNormalSpeechAndNeverExceedsCeiling() {
        assertEquals(0f, AudioPcmRecorder.softLimitSample(0f), 0.001f)
        assertEquals(18_500f, AudioPcmRecorder.softLimitSample(18_500f), 0.001f)
        assertEquals(-24_000f, AudioPcmRecorder.softLimitSample(-24_000f), 0.001f)

        val extremePos = AudioPcmRecorder.softLimitSample(120_000f)
        val extremeNeg = AudioPcmRecorder.softLimitSample(-120_000f)
        assertTrue(extremePos > 24_000f && extremePos < AudioPcmRecorder.LIMITER_CEILING)
        assertTrue(extremeNeg < -24_000f && extremeNeg > -AudioPcmRecorder.LIMITER_CEILING)
        assertEquals(extremePos, -extremeNeg, 0.01f)
    }

    @Test
    fun dualTrackMixerPreventsClippingOnSimultaneousPeaks() {
        val loudBoth = AudioPcmRecorder.mixDualTrackSample(30_000, 30_000)
        assertTrue(abs(loudBoth) < AudioPcmRecorder.LIMITER_CEILING.toInt())
        assertTrue(loudBoth > 24_000)

        val quietMixed = AudioPcmRecorder.mixDualTrackSample(10_000, 0)
        assertEquals(7_000, quietMixed)
    }

    @Test
    fun peakAwareTargetGainBoostsQuietSpeechAndDucksOnLoudPlosives() {
        val boosted = AudioPcmRecorder.computeTargetGain(
            rms = 1_200f,
            peak = 4_000,
            currentGain = 1.0f,
            targetRms = 3_400f,
            minGain = 0.70f,
            maxGain = 3.2f
        )
        assertTrue(boosted > 2.5f && boosted <= 3.2f)

        val ducked = AudioPcmRecorder.computeTargetGain(
            rms = 3_000f,
            peak = 30_000,
            currentGain = 2.0f,
            targetRms = 3_400f,
            minGain = 0.70f,
            maxGain = 3.2f
        )
        assertEquals(0.80f, ducked, 0.01f)

        val floorDecay = AudioPcmRecorder.computeTargetGain(
            rms = 40f,
            peak = 120,
            currentGain = 2.0f,
            targetRms = 3_400f,
            minGain = 0.70f,
            maxGain = 3.2f
        )
        assertEquals(1.84f, floorDecay, 0.01f)
    }

    @Test
    fun mediaRecorderSourceOrderPrefersVoiceRecognitionUnlessCommRequested() {
        assertEquals(
            listOf(
                RecordingPlan.SRC_VOICE_RECOGNITION,
                RecordingPlan.SRC_MIC,
                RecordingPlan.SRC_VOICE_COMMUNICATION
            ),
            CallRecorder.mediaRecorderFallbackSources(
                requestedSource = RecordingPlan.SRC_MIC,
                accessibilityArmed = true,
                onSpeaker = true
            )
        )
        assertEquals(
            listOf(
                RecordingPlan.SRC_VOICE_COMMUNICATION,
                RecordingPlan.SRC_VOICE_RECOGNITION,
                RecordingPlan.SRC_MIC
            ),
            CallRecorder.mediaRecorderFallbackSources(
                requestedSource = RecordingPlan.SRC_VOICE_COMMUNICATION,
                accessibilityArmed = false,
                onSpeaker = false
            )
        )
    }

    @Test
    fun mediaRecorderRatesAndBitRatesScaleCleanly() {
        assertEquals(listOf(48_000, 16_000, 8_000), CallRecorder.mediaRecorderSampleRates(16_000))
        assertEquals(128_000, CallRecorder.mediaRecorderBitRateForRate(48_000))
        assertEquals(64_000, CallRecorder.mediaRecorderBitRateForRate(16_000))
        assertEquals(32_000, CallRecorder.mediaRecorderBitRateForRate(8_000))

        assertEquals(96_000, CallRecorder.aacEncodeBitRateForRate(48_000))
        assertEquals(64_000, CallRecorder.aacEncodeBitRateForRate(16_000))
        assertEquals(32_000, CallRecorder.aacEncodeBitRateForRate(8_000))
    }

    @Test
    fun mediaRecorderLabelsStayHonestAboutFallbackSource() {
        assertTrue(CallRecorder.mediaRecorderSourceLabel(RecordingPlan.SRC_VOICE_RECOGNITION, true).contains("تعرف صوتي"))
        assertTrue(CallRecorder.mediaRecorderSourceLabel(RecordingPlan.SRC_VOICE_RECOGNITION, true).contains("مكبر"))
        assertTrue(CallRecorder.mediaRecorderSourceLabel(RecordingPlan.SRC_VOICE_COMMUNICATION, false).contains("اتصال"))
    }
}
