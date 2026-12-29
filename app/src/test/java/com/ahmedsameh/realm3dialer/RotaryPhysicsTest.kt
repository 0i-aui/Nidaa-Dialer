package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RotaryPhysicsTest {

    private fun simulateReturn(
        fromDeg: Double,
        releaseVel: Double = 0.0,
        dtSec: Double = 0.016
    ): SimulationSummary {
        val physics = RotarySpringPhysics()
        physics.startReturn(fromDeg, releaseVel)
        var ticks = 0
        var restHits = 0
        var minAngle = 0.0
        var frames = 0
        var lastResult: RotarySpringPhysics.StepResult? = null
        while (physics.isRunning && frames < 400) {
            val r = physics.step(dtSec)
            ticks += r.crossedClickBuckets.size
            if (r.hitRestStop) restHits++
            if (r.angleDeg < minAngle) minAngle = r.angleDeg
            lastResult = r
            frames++
        }
        return SimulationSummary(
            frames = frames,
            elapsedSec = frames * dtSec,
            ticks = ticks,
            restHits = restHits,
            minAngle = minAngle,
            settled = lastResult?.settled == true,
            finalAngle = physics.angleDeg
        )
    }

    private data class SimulationSummary(
        val frames: Int,
        val elapsedSec: Double,
        val ticks: Int,
        val restHits: Int,
        val minAngle: Double,
        val settled: Boolean,
        val finalAngle: Double
    )

    @Test
    fun zeroPullReturnIsGovernorPacedAndEmitsEveryPulseTick() {
        val reqZero = RotaryDialGeometry.requiredRotationDeg('0')
        val summary = simulateReturn(reqZero)

        assertTrue("wheel must settle cleanly", summary.settled)
        assertEquals(0.0, summary.finalAngle, 0.001)
        assertEquals("rest stop must trigger exactly once", 1, summary.restHits)
        assertEquals(
            "crossed return ticks must match expected 15-degree buckets",
            DialSoundLogic.returnClicks(reqZero),
            summary.ticks
        )
        assertTrue(
            "rebound must stay subtle within MIN_BOUNCE_DEG",
            summary.minAngle >= RotarySpringPhysics.MIN_BOUNCE_DEG && summary.minAngle < 0.0
        )
        assertTrue(
            "long pull return should take realistic governor time",
            summary.elapsedSec in 0.55..1.20
        )
    }

    @Test
    fun shortPullReturnsFasterThanLongPull() {
        val oneSummary = simulateReturn(RotaryDialGeometry.requiredRotationDeg('1'))
        val zeroSummary = simulateReturn(RotaryDialGeometry.requiredRotationDeg('0'))

        assertTrue(oneSummary.settled)
        assertEquals(1, oneSummary.restHits)
        assertEquals(DialSoundLogic.returnClicks(RotaryDialGeometry.requiredRotationDeg('1')), oneSummary.ticks)
        assertTrue(oneSummary.elapsedSec < zeroSummary.elapsedSec)
        assertTrue(oneSummary.ticks < zeroSummary.ticks)
    }

    @Test
    fun oversizedFrameDeltaRemainsStableAndFinite() {
        val physics = RotarySpringPhysics()
        physics.startReturn(RotaryDialGeometry.requiredRotationDeg('9'), 200.0)
        val step = physics.step(0.50) // clamped internally to MAX_DT_SEC
        assertTrue(step.angleDeg.isFinite())
        assertTrue(step.velocityDegPerSec.isFinite())
        assertTrue(
            "velocity must not exceed governor cap in return direction",
            abs(step.velocityDegPerSec) <= RotarySpringPhysics.GOVERNOR_SPEED_DEG_PER_SEC + 1.0
        )
    }

    @Test
    fun stopBumpReboundsNegativeAndDecaysToZero() {
        val atImpact = RotarySpringPhysics.stopBumpOffsetDeg(0.0, 1.0f)
        assertTrue("stop bump should kick back away from stop", atImpact < -1.0)
        val late = RotarySpringPhysics.stopBumpOffsetDeg(0.25, 1.0f)
        assertEquals(0.0, late, 0.0001)
        val before = RotarySpringPhysics.stopBumpOffsetDeg(-0.01, 1.0f)
        assertEquals(0.0, before, 0.0001)
    }

    @Test
    fun angularVelocityEstimatorTracksClockwiseDragAndResets() {
        val est = AngularVelocityEstimator(windowMs = 100L)
        assertEquals(0.0, est.estimateVelocityDegPerSec(100L), 0.001)

        est.addSample(100L, 10.0)
        est.addSample(116L, 10.0)
        est.addSample(132L, 10.0)
        val vel = est.estimateVelocityDegPerSec(132L)
        assertTrue("expected strong clockwise velocity, got $vel", vel > 400.0)

        // Samples outside the window expire cleanly.
        assertEquals(0.0, est.estimateVelocityDegPerSec(500L), 0.001)

        est.addSample(510L, -12.0)
        est.reset()
        assertEquals(0.0, est.estimateVelocityDegPerSec(515L), 0.001)
    }

    @Test
    fun physicsResetClearsRunningStateImmediately() {
        val physics = RotarySpringPhysics()
        physics.startReturn(180.0, 0.0)
        assertTrue(physics.isRunning)
        physics.reset()
        assertFalse(physics.isRunning)
        assertEquals(0.0, physics.angleDeg, 0.0001)
        assertEquals(0.0, physics.velocityDegPerSec, 0.0001)
    }
}
