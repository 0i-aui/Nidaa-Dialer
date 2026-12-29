package com.ahmedsameh.realm3dialer

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

/**
 * Pure JVM-testable physics engine modeling a vintage governor-regulated
 * rotary telephone wheel:
 * - Smooth spring acceleration out of the finger stop.
 * - Centrifugal governor speed cap during the main return sweep so every
 *   15-degree pulse click sounds rhythmically even (just like real hardware).
 * - Crisp damped mechanical rebound against the rest stop at 0 degrees.
 * - Elastic finger-stop bounce offset computed without competing animators.
 */
class RotarySpringPhysics {

    data class StepResult(
        val angleDeg: Double,
        val velocityDegPerSec: Double,
        val crossedClickBuckets: List<Int>,
        val hitRestStop: Boolean,
        val impactIntensity: Float,
        val settled: Boolean
    )

    companion object {
        /** Stiffness pulling the wheel back toward rest (0 deg). */
        const val SPRING_K = 68.0

        /** Viscous damping during free oscillation / rest settle. */
        const val RETURN_DAMPING = 10.5

        /** High-damping settle once the wheel bounces off the rest stop. */
        const val SETTLE_DAMPING = 18.0

        /** Centrifugal governor return cap (deg/sec) for rhythmic pulse clicks. */
        const val GOVERNOR_SPEED_DEG_PER_SEC = 510.0

        /** Maximum forward (clockwise) momentum allowed on release. */
        const val MAX_RELEASE_VEL_DEG_PER_SEC = 420.0

        /** Fraction of impact velocity reflected off the rest stop. */
        const val REST_BOUNCE_FACTOR = 0.20

        /** Hard clamp for the micro-rebound past 0 degrees (never wild). */
        const val MIN_BOUNCE_DEG = -3.4

        /** Maximum frame step (seconds) to keep physics stable across drops. */
        const val MAX_DT_SEC = 0.04

        /** Rest settle tolerances. */
        const val SETTLE_ANGLE_DEG = 0.35
        const val SETTLE_VELOCITY_DEG_PER_SEC = 10.0

        /**
         * Decaying elastic kick offset (in degrees) when a dragged finger hole
         * hits the metallic finger stop. Returns negative degrees (rebound away
         * from the stop) settling cleanly back to 0.
         */
        fun stopBumpOffsetDeg(elapsedSec: Double, impactRatio: Float): Double {
            if (elapsedSec < 0.0 || elapsedSec >= 0.22) return 0.0
            val amp = 1.6 + impactRatio.coerceIn(0f, 1f) * 2.2
            return -amp * exp(-elapsedSec * 22.0) * cos(elapsedSec * 32.0)
        }
    }

    var angleDeg: Double = 0.0
        private set

    var velocityDegPerSec: Double = 0.0
        private set

    var isRunning: Boolean = false
        private set

    private var hasHitRestStop = false
    private var lastClickBucket = 0
    private var initialAngleDeg = 0.0

    /** Starts a spring-and-governor return from [fromAngleDeg] with pointer momentum. */
    fun startReturn(fromAngleDeg: Double, releaseVelocityDegPerSec: Double = 0.0) {
        angleDeg = fromAngleDeg.coerceAtLeast(0.0)
        initialAngleDeg = angleDeg
        velocityDegPerSec = releaseVelocityDegPerSec.coerceIn(
            -GOVERNOR_SPEED_DEG_PER_SEC,
            MAX_RELEASE_VEL_DEG_PER_SEC
        )
        hasHitRestStop = false
        lastClickBucket = DialSoundLogic.clickBucket(angleDeg)
        isRunning = angleDeg > SETTLE_ANGLE_DEG || abs(velocityDegPerSec) > SETTLE_VELOCITY_DEG_PER_SEC
        if (!isRunning) {
            angleDeg = 0.0
            velocityDegPerSec = 0.0
        }
    }

    /** Stops and resets the physics state immediately. */
    fun reset() {
        angleDeg = 0.0
        velocityDegPerSec = 0.0
        initialAngleDeg = 0.0
        hasHitRestStop = false
        lastClickBucket = 0
        isRunning = false
    }

    /**
     * Progress in `0f..1f` (`1f` at start of return, `0f` at rest).
     * Never goes negative during the tiny rest-stop rebound.
     */
    fun progressFraction(): Float {
        if (initialAngleDeg <= 0.5) return 0f
        return (angleDeg / initialAngleDeg).toFloat().coerceIn(0f, 1f)
    }

    /** Current normalized angular speed in `0f..1f` relative to governor cap. */
    fun speedRatio(): Float =
        (abs(velocityDegPerSec) / GOVERNOR_SPEED_DEG_PER_SEC).toFloat().coerceIn(0f, 1f)

    /** Advances the wheel by [rawDtSec] seconds and reports crossed audio boundaries. */
    fun step(rawDtSec: Double): StepResult {
        if (!isRunning) {
            return StepResult(
                angleDeg = 0.0,
                velocityDegPerSec = 0.0,
                crossedClickBuckets = emptyList(),
                hitRestStop = false,
                impactIntensity = 0f,
                settled = true
            )
        }

        val dt = rawDtSec.coerceIn(0.0, MAX_DT_SEC)
        if (dt <= 0.0) {
            return StepResult(angleDeg, velocityDegPerSec, emptyList(), false, 0f, false)
        }

        val prevAngle = angleDeg
        val subSteps = if (dt > 0.012) 2 else 1
        val subDt = dt / subSteps

        var hitRestThisFrame = false
        var impactIntensity = 0f

        for (i in 0 until subSteps) {
            val damping = if (hasHitRestStop) SETTLE_DAMPING else RETURN_DAMPING
            // Strong spring bias pulls quickly into the governor sweep even from low angles.
            val springForce = -SPRING_K * angleDeg
            val extraBias = if (!hasHitRestStop && angleDeg > 6.0) -900.0 else 0.0
            val accel = springForce + extraBias - damping * velocityDegPerSec
            velocityDegPerSec += accel * subDt

            // Centrifugal governor caps return speed while sweeping back across the digits.
            if (!hasHitRestStop && velocityDegPerSec < -GOVERNOR_SPEED_DEG_PER_SEC) {
                velocityDegPerSec = -GOVERNOR_SPEED_DEG_PER_SEC
            }

            angleDeg += velocityDegPerSec * subDt

            // Detect physical rest-stop contact on the downward crossing of 0 degrees.
            if (!hasHitRestStop && prevAngle > 0.0 && angleDeg <= 0.0 && velocityDegPerSec < 0.0) {
                hasHitRestStop = true
                hitRestThisFrame = true
                val impactSpeed = abs(velocityDegPerSec)
                impactIntensity = (impactSpeed / GOVERNOR_SPEED_DEG_PER_SEC).toFloat().coerceIn(0.2f, 1f)
                angleDeg = 0.0
                velocityDegPerSec = -(impactSpeed * REST_BOUNCE_FACTOR).coerceAtMost(140.0)
            }

            if (hasHitRestStop && angleDeg < MIN_BOUNCE_DEG) {
                angleDeg = MIN_BOUNCE_DEG
                if (velocityDegPerSec < 0.0) velocityDegPerSec = -velocityDegPerSec * 0.3
            }
        }

        // Report every crossed 15-degree pulse boundary (only on positive sweep toward rest).
        val crossed = mutableListOf<Int>()
        if (!hasHitRestStop || prevAngle > 0.0) {
            val newBucket = DialSoundLogic.clickBucket(angleDeg.coerceAtLeast(0.0))
            if (newBucket < lastClickBucket) {
                for (b in (lastClickBucket - 1) downTo newBucket) {
                    crossed.add(b)
                }
                lastClickBucket = newBucket
            } else if (newBucket > lastClickBucket) {
                lastClickBucket = newBucket
            }
        }

        val settled = hasHitRestStop &&
            abs(angleDeg) <= SETTLE_ANGLE_DEG &&
            abs(velocityDegPerSec) <= SETTLE_VELOCITY_DEG_PER_SEC

        if (settled) {
            angleDeg = 0.0
            velocityDegPerSec = 0.0
            isRunning = false
        }

        return StepResult(
            angleDeg = angleDeg,
            velocityDegPerSec = velocityDegPerSec,
            crossedClickBuckets = crossed,
            hitRestStop = hitRestThisFrame,
            impactIntensity = impactIntensity,
            settled = settled
        )
    }
}

/**
 * Lightweight smoothed pointer angular velocity tracker (degrees / second)
 * so flicking or gently releasing the rotary wheel carries realistic momentum.
 */
class AngularVelocityEstimator(private val windowMs: Long = 90L) {
    private val maxSamples = 8
    private val times = LongArray(maxSamples)
    private val deltas = DoubleArray(maxSamples)
    private var head = 0
    private var count = 0

    fun reset() {
        head = 0
        count = 0
    }

    fun addSample(timeMs: Long, deltaDeg: Double) {
        times[head] = timeMs
        deltas[head] = deltaDeg
        head = (head + 1) % maxSamples
        if (count < maxSamples) count++
    }

    /** Returns smoothed angular velocity in degrees per second (positive = clockwise). */
    fun estimateVelocityDegPerSec(nowMs: Long): Double {
        if (count == 0) return 0.0
        var sumDelta = 0.0
        var oldestTime = nowMs
        var validCount = 0
        for (i in 0 until count) {
            val idx = (head - 1 - i + maxSamples) % maxSamples
            val t = times[idx]
            if (nowMs - t > windowMs) break
            sumDelta += deltas[idx]
            if (t < oldestTime) oldestTime = t
            validCount++
        }
        if (validCount == 0) return 0.0
        val spanMs = (nowMs - oldestTime).coerceAtLeast(16L)
        return (sumDelta / (spanMs / 1000.0)).coerceIn(-900.0, 900.0)
    }
}
