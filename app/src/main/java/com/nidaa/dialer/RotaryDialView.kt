package com.nidaa.dialer

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure geometry for the analog rotary dial. Angles follow screen coordinates:
 * 0 degrees is east (3 o'clock) and positive angles rotate clockwise, so
 * digit 1 sits just above east and the sequence runs counter-clockwise
 * (up, left, down) leaving a finger-stop gap in the south-east. Digit 0 is
 * at 75 degrees (bottom, slightly right), like a classic rotary phone.
 *
 * Dialing is a real rotary drag: press a digit hole, rotate clockwise with
 * your finger until the digit reaches the finger stop at [STOP_DEG], lift
 * your finger, and the governor-regulated wheel springs back; the digit is
 * entered only when the return completes (within [COMPLETE_TOLERANCE_DEG]
 * of the stop). Lifting early cancels cleanly and never enters a wrong digit.
 */
object RotaryDialGeometry {
    const val DIGITS = "1234567890"
    const val START_DEG = -15.0
    const val STEP_DEG = -30.0
    const val HIT_TOLERANCE_DEG = 18.0

    /** Finger-stop position (south-east), matches the painted wedge. */
    const val STOP_DEG = 38.0

    /** Releasing within this many degrees of the stop still counts as dialed. */
    const val COMPLETE_TOLERANCE_DEG = 7.0

    fun normalize(deg: Double): Double {
        var r = deg % 360.0
        if (r < 0.0) r += 360.0
        return r
    }

    fun angleForIndex(index: Int): Double {
        require(index in DIGITS.indices) { "index out of range" }
        return normalize(START_DEG + STEP_DEG * index)
    }

    fun angleForDigit(digit: Char): Double = angleForIndex(DIGITS.indexOf(digit))

    fun angularDiff(a: Double, b: Double): Double {
        val d = abs(normalize(a) - normalize(b))
        return if (d > 180.0) 360.0 - d else d
    }

    /** Signed smallest drag delta in (-180, 180]; positive is clockwise. */
    fun signedDeltaDeg(fromDeg: Double, toDeg: Double): Double {
        var d = normalize(toDeg - fromDeg)
        if (d > 180.0) d -= 360.0
        return d
    }

    fun digitForAngle(deg: Double): Char? {
        var best: Char? = null
        var bestDiff = Double.MAX_VALUE
        DIGITS.forEachIndexed { index, digit ->
            val diff = angularDiff(deg, angleForIndex(index))
            if (diff < bestDiff) {
                bestDiff = diff
                best = digit
            }
        }
        return if (bestDiff <= HIT_TOLERANCE_DEG) best else null
    }

    fun position(cx: Double, cy: Double, radius: Double, digit: Char): Pair<Double, Double> {
        val rad = Math.toRadians(angleForDigit(digit))
        return Pair(cx + radius * cos(rad), cy + radius * sin(rad))
    }

    /** Clockwise rotation that brings [digit] from rest onto the finger stop. */
    fun requiredRotationDeg(digit: Char): Double =
        normalize(STOP_DEG - angleForDigit(digit))

    /** The wheel cannot pass the stop (or go backwards past rest). */
    fun clampedRotationDeg(digit: Char, requestedDeg: Double): Double =
        requestedDeg.coerceIn(0.0, requiredRotationDeg(digit))

    /** True when the drag reached the stop (within tolerance) on release. */
    fun isCompleted(digit: Char, rotationDeg: Double): Boolean =
        rotationDeg >= requiredRotationDeg(digit) - COMPLETE_TOLERANCE_DEG

    fun shouldEnterOnRelease(digit: Char, rotationDeg: Double): Boolean =
        isCompleted(digit, rotationDeg)

    /** Longer pulls (9, 0) take proportionally longer to spring back. */
    fun returnDurationMs(rotationDeg: Double): Long =
        (260.0 + rotationDeg.absoluteValue * 1.15).toLong().coerceIn(260L, 680L)
}

/**
 * Pure fit math for the dialpad panel: the rotary disc is sized from the
 * space actually left after the fixed chrome (number field, SIM chip,
 * bottom navigation), so the whole pad fits short screens with no scrolling.
 */
object DialpadFit {
    const val MIN_DISC_DP = 176.0
    const val MAX_DISC_DP = 360.0
    const val EXTRA_ROW_DP = 62.0
    const val SUGGESTIONS_ZONE_DP = 112.0
    const val ANALOG_SUGGESTIONS_ZONE_DP = 56.0
    const val PANEL_HORIZONTAL_PADDING_DP = 36.0
    const val PLATE_PAD_DP = 4.0
    const val ORBIT_FRACTION = 0.74
    const val HOLE_DIAMETER_FRACTION_OF_SPACING = 0.80
    const val TOUCH_HIT_FACTOR = 1.6

    fun suggestionsZoneHeightDp(analog: Boolean): Double =
        if (analog) ANALOG_SUGGESTIONS_ZONE_DP else SUGGESTIONS_ZONE_DP

    fun discSizeDp(availableWidthDp: Double, availableHeightDp: Double): Double {
        val byHeight = availableHeightDp - EXTRA_ROW_DP
        return minOf(availableWidthDp, byHeight).coerceIn(MIN_DISC_DP, MAX_DISC_DP)
    }

    fun stableDiscSizeDp(
        screenWidthDp: Double,
        screenHeightDp: Double,
        fixedChromeDp: Double
    ): Double {
        val keysHeightDp = remainingForKeysDp(screenHeightDp, fixedChromeDp)
        return discSizeDp(screenWidthDp - PANEL_HORIZONTAL_PADDING_DP, keysHeightDp)
    }

    fun rotaryBlockHeightDp(discSizeDp: Double): Double = discSizeDp + EXTRA_ROW_DP

    fun remainingForKeysDp(totalHeightDp: Double, fixedChromeDp: Double): Double =
        (totalHeightDp - fixedChromeDp).coerceAtLeast(0.0)

    fun fitsWithoutScroll(neededHeightDp: Double, availableHeightDp: Double): Boolean =
        neededHeightDp <= availableHeightDp

    fun orbitRadiusDp(discSizeDp: Double): Double =
        ((discSizeDp / 2.0) - PLATE_PAD_DP).coerceAtLeast(0.0) * ORBIT_FRACTION

    fun adjacentHoleSpacingDp(discSizeDp: Double): Double {
        val halfStepRad = Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0)
        return 2.0 * orbitRadiusDp(discSizeDp) * sin(halfStepRad)
    }

    fun holeDiameterDp(discSizeDp: Double): Double =
        adjacentHoleSpacingDp(discSizeDp) * HOLE_DIAMETER_FRACTION_OF_SPACING

    fun holeGapDp(discSizeDp: Double): Double =
        adjacentHoleSpacingDp(discSizeDp) - holeDiameterDp(discSizeDp)
}

/**
 * Crisp mechanical vibration helper backed by [Vibrator] one-shot effects
 * (normal VIBRATE permission, no runtime prompt). Falls back safely to
 * [View.performHapticFeedback] when hardware or amplitude control is absent.
 */
private class RotaryHaptics(private val host: View) {
    private val vibrator: Vibrator? = runCatching {
        host.context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }
    }.getOrNull()

    private fun fire(durationMs: Long, amplitude: Int, fallbackConstant: Int) {
        if (!host.isHapticFeedbackEnabled) return
        val v = vibrator
        if (v != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amp = amplitude.coerceIn(1, 255)
            val ok = runCatching {
                val effect = if (v.hasAmplitudeControl()) {
                    VibrationEffect.createOneShot(durationMs, amp)
                } else {
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                v.vibrate(effect)
            }.isSuccess
            if (ok) return
        }
        runCatching { host.performHapticFeedback(fallbackConstant) }
    }

    fun tickForward() = fire(11L, 110, HapticFeedbackConstants.CLOCK_TICK)

    fun stopImpact(ratio: Float) {
        val amp = (180f + ratio.coerceIn(0f, 1f) * 55f).toInt()
        fire(26L, amp, HapticFeedbackConstants.LONG_PRESS)
    }

    fun springRelease(progress: Float) {
        val amp = (155f + progress.coerceIn(0f, 1f) * 45f).toInt()
        fire(15L, amp, HapticFeedbackConstants.CLOCK_TICK)
    }

    fun tickReturn(progress: Float, speedRatio: Float) {
        val amp = (150f + speedRatio.coerceIn(0f, 1f) * 40f + progress.coerceIn(0f, 1f) * 25f).toInt()
        fire(16L, amp, HapticFeedbackConstants.CLOCK_TICK)
    }

    fun restClack(intensity: Float) {
        val amp = (205f + intensity.coerceIn(0f, 1f) * 45f).toInt()
        fire(30L, amp, HapticFeedbackConstants.LONG_PRESS)
    }
}

/**
 * Upright bold white digit with crisp dark outline matching the glossy
 * dark-teal rotary dial wells.
 */
private class RotaryDigitView(
    context: Context,
    val digit: Char
) : View(context) {

    private var active = false
    private val textStr = digit.toString()
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        textAlign = Paint.Align.CENTER
        typeface = UiKit.numeric(context, bold = true)
        color = Color.argb(235, 0x01, 0x0C, 0x0F)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = UiKit.numeric(context, bold = true)
        color = Color.WHITE
    }

    fun setDigitActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        fillPaint.color = if (isActive) Color.rgb(0xC9, 0xFF, 0xF7) else Color.WHITE
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val sizePx = (minOf(w, h) * 0.64f).coerceAtLeast(10f)
        strokePaint.textSize = sizePx
        strokePaint.strokeWidth = (sizePx * 0.14f).coerceAtLeast(2.4f)
        fillPaint.textSize = sizePx
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val fm = fillPaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(textStr, cx, baseline, strokePaint)
        canvas.drawText(textStr, cx, baseline, fillPaint)
    }
}

/**
 * Glossy mottled dark-teal enamel dome background for the center Call button,
 * complete with recessed black inner bevel and curved top specular glass sheen.
 */
private class CenterDomeDrawable(
    private val readyProvider: () -> Boolean
) : Drawable() {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stipplePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val sheenRect = RectF()
    private val dots: FloatArray = FloatArray(140) // 70 (dx, dy) pairs in unit disc

    init {
        val rng = java.util.Random(20261229L)
        for (i in 0 until 70) {
            val r = kotlin.math.sqrt(rng.nextDouble()) * 0.88
            val theta = rng.nextDouble() * Math.PI * 2.0
            dots[i * 2] = (r * cos(theta)).toFloat()
            dots[i * 2 + 1] = (r * sin(theta)).toFloat()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val r = (minOf(b.width(), b.height()) / 2f).coerceAtLeast(1f)
        val ready = readyProvider()

        bgPaint.shader = RadialGradient(
            cx, cy + r * 0.08f, r * 1.05f,
            if (ready) {
                intArrayOf(
                    Color.rgb(0x1E, 0xA8, 0xA0),
                    Color.rgb(0x0D, 0x6A, 0x66),
                    Color.rgb(0x04, 0x2E, 0x30),
                    Color.rgb(0x01, 0x12, 0x14)
                )
            } else {
                intArrayOf(
                    Color.rgb(0x14, 0x84, 0x85),
                    Color.rgb(0x09, 0x4E, 0x52),
                    Color.rgb(0x03, 0x23, 0x26),
                    Color.rgb(0x01, 0x0D, 0x10)
                )
            },
            floatArrayOf(0f, 0.48f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, bgPaint)

        // Subtle vintage mottled enamel texture dots inside the dome
        stipplePaint.color = Color.argb(if (ready) 40 else 30, 0x00, 0x14, 0x16)
        val dotR = (r * 0.032f).coerceAtLeast(1.2f)
        for (i in 0 until 70) {
            val dx = cx + dots[i * 2] * r
            val dy = cy + dots[i * 2 + 1] * r
            canvas.drawCircle(dx, dy, if (i % 3 == 0) dotR * 1.5f else dotR, stipplePaint)
        }

        // Curved glossy glass specular sheen across upper dome
        val sw = r * 0.82f
        val sh = r * 0.50f
        sheenRect.set(cx - sw, cy - r * 0.92f, cx + sw, cy - r * 0.92f + sh * 1.4f)
        sheenPaint.shader = LinearGradient(
            cx, sheenRect.top, cx, sheenRect.bottom,
            intArrayOf(
                Color.argb(if (ready) 130 else 108, 0xA8, 0xFF, 0xF7),
                Color.argb(12, 0x64, 0xFF, 0xEA),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawOval(sheenRect, sheenPaint)

        // Crisp dark recessed bevel border
        rimPaint.strokeWidth = (r * 0.07f).coerceAtLeast(2f)
        rimPaint.color = Color.argb(225, 0x01, 0x0D, 0x10)
        canvas.drawCircle(cx, cy, r - rimPaint.strokeWidth / 2f, rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        sheenPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Custom glowing aqua-cyan retro handset with spiral coiled cord drawn cleanly
 * at any scale inside the center Call button dome.
 */
private class RetroHandsetView(context: Context) : View(context) {
    private var ready = false
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(185, 0x05, 0x3D, 0x3F)
    }
    private val cordPath = Path()
    private val handlePath = Path()
    private val handleRect = RectF()

    fun setCallReady(isReady: Boolean) {
        if (ready == isReady) return
        ready = isReady
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f

        val mainColor = if (ready) Color.rgb(0xA7, 0xFF, 0xF8) else Color.rgb(0x52, 0xFA, 0xEB)
        val darkEdge = if (ready) Color.rgb(0x30, 0xDF, 0xD2) else Color.rgb(0x18, 0xC4, 0xBE)

        canvas.save()
        // Slightly tilt the handset diagonally like the classic photo
        canvas.translate(cx, cy - s * 0.04f)
        canvas.rotate(-22f)

        // Coiled retro spiral cord dangling beneath lower earpiece
        cordPath.reset()
        cordPath.moveTo(s * 0.07f, s * 0.34f)
        cordPath.cubicTo(s * 0.17f, s * 0.36f, s * 0.02f, s * 0.42f, s * 0.09f, s * 0.46f)
        cordPath.cubicTo(s * 0.15f, s * 0.50f, s * -0.02f, s * 0.49f, s * 0.01f, s * 0.55f)
        cordPath.cubicTo(s * 0.04f, s * 0.60f, s * -0.10f, s * 0.56f, s * -0.12f, s * 0.61f)
        cordPaint.strokeWidth = s * 0.036f
        cordPaint.color = Color.argb(115, 0x02, 0x16, 0x18)
        canvas.save()
        canvas.translate(0f, s * 0.02f)
        canvas.drawPath(cordPath, cordPaint)
        canvas.restore()
        cordPaint.color = Color.rgb(0xD4, 0xDE, 0xE2)
        canvas.drawPath(cordPath, cordPaint)

        // Curved handset bridge
        handlePath.reset()
        handlePath.moveTo(-s * 0.07f, -s * 0.27f)
        handlePath.cubicTo(-s * 0.24f, -s * 0.14f, -s * 0.24f, s * 0.14f, -s * 0.07f, s * 0.27f)
        glowPaint.strokeWidth = s * 0.19f
        glowPaint.color = Color.argb(if (ready) 92 else 62, 0x45, 0xFF, 0xEF)
        canvas.drawPath(handlePath, glowPaint)

        glowPaint.strokeWidth = s * 0.135f
        glowPaint.color = mainColor
        canvas.drawPath(handlePath, glowPaint)

        // Top earpiece cup
        bodyPaint.shader = RadialGradient(
            -s * 0.01f, -s * 0.30f, s * 0.18f,
            intArrayOf(Color.WHITE, mainColor, darkEdge),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        handleRect.set(-s * 0.13f, -s * 0.42f, s * 0.15f, -s * 0.18f)
        canvas.drawOval(handleRect, bodyPaint)
        // Acoustic dots on earpiece
        val eCx = s * 0.03f
        val eCy = -s * 0.30f
        for (a in 0 until 6) {
            val rad = Math.toRadians(a * 60.0)
            canvas.drawCircle(
                eCx + cos(rad).toFloat() * s * 0.042f,
                eCy + sin(rad).toFloat() * s * 0.038f,
                s * 0.011f,
                holePaint
            )
        }
        canvas.drawCircle(eCx, eCy, s * 0.011f, holePaint)

        // Bottom mouthpiece cup
        bodyPaint.shader = RadialGradient(
            -s * 0.01f, s * 0.30f, s * 0.18f,
            intArrayOf(Color.WHITE, mainColor, darkEdge),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        handleRect.set(-s * 0.13f, s * 0.18f, s * 0.15f, s * 0.42f)
        canvas.drawOval(handleRect, bodyPaint)
        val mCx = s * 0.03f
        val mCy = s * 0.30f
        for (a in 0 until 6) {
            val rad = Math.toRadians(a * 60.0)
            canvas.drawCircle(
                mCx + cos(rad).toFloat() * s * 0.042f,
                mCy + sin(rad).toFloat() * s * 0.038f,
                s * 0.011f,
                holePaint
            )
        }
        canvas.drawCircle(mCx, mCy, s * 0.011f, holePaint)

        canvas.restore()
    }
}

/**
 * Stationary vintage dark-teal base plate beneath the brushed-silver rotating
 * wheel: ambient drop shadow, glossy deep-teal recessed digit wells with upper
 * specular glass sheen, recessed center cavity, and live pull-progress arc.
 */
class RotaryDiscView(context: Context) : View(context) {

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var orbit = 0f
    private var holeRadius = 0f
    private var progressFraction = 0f
    private var progressReady = false
    private var activeDigit: Char? = null

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val darkBackingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x04, 0x16, 0x18)
    }
    private val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wellSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wellStipplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 0x00, 0x12, 0x14)
    }
    private val wellRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.2f)
        color = Color.rgb(0x02, 0x0D, 0x0F)
    }
    private val wellHighlightRect = RectF()
    private val arcTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(72, 0x03, 0x20, 0x22)
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(185, 0x45, 0xF7, 0xE6)
    }
    private val guideRect = RectF()

    fun setDragFeedback(progress: Float, ready: Boolean, digit: Char?) {
        val clampedP = progress.coerceIn(0f, 1f)
        if (progressFraction == clampedP && progressReady == ready && activeDigit == digit) return
        progressFraction = clampedP
        progressReady = ready
        activeDigit = digit
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val pad = UiKit.dpF(context, DialpadFit.PLATE_PAD_DP.toFloat())
        radius = (minOf(w, h) / 2f - pad).coerceAtLeast(0f)
        if (radius <= 0f) return

        orbit = radius * DialpadFit.ORBIT_FRACTION.toFloat()
        val spacing = 2f * orbit * sin(Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0)).toFloat()
        holeRadius = spacing * DialpadFit.HOLE_DIAMETER_FRACTION_OF_SPACING.toFloat() / 2f

        shadowPaint.shader = RadialGradient(
            cx, cy + UiKit.dpF(context, 4f), radius * 1.04f,
            intArrayOf(
                Color.argb(95, 6, 12, 18),
                Color.argb(40, 6, 12, 18),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.84f, 0.94f, 1f),
            Shader.TileMode.CLAMP
        )

        bezelPaint.shader = LinearGradient(
            cx - radius, cy - radius, cx + radius, cy + radius,
            intArrayOf(
                Color.rgb(0xF6, 0xF8, 0xFA),
                Color.rgb(0x9A, 0xA2, 0xAC),
                Color.rgb(0x5B, 0x62, 0x6C),
                Color.rgb(0xDF, 0xE4, 0xEA)
            ),
            floatArrayOf(0f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        val arcRadius = radius * 0.445f
        arcRect.set(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius)
        arcPaint.strokeWidth = UiKit.dpF(context, 4.5f)
        arcTrackPaint.strokeWidth = UiKit.dpF(context, 4.5f)

        val guideR = radius * 0.945f
        guideRect.set(cx - guideR, cy - guideR, cx + guideR, cy + guideR)
        guidePaint.strokeWidth = UiKit.dpF(context, 3f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return

        // Ambient shadow + machined outer silver bevel
        canvas.drawCircle(cx, cy + UiKit.dpF(context, 3f), radius * 1.03f, shadowPaint)
        canvas.drawCircle(cx, cy, radius, bezelPaint)
        // Dark recessed interior backing visible through the punched silver wheel
        canvas.drawCircle(cx, cy, radius * 0.955f, darkBackingPaint)

        // Glossy deep-teal recessed enamel wells behind each stationary digit
        val wr = holeRadius * 1.02f
        for (digit in RotaryDialGeometry.DIGITS) {
            val (dx, dy) = RotaryDialGeometry.position(cx.toDouble(), cy.toDouble(), orbit.toDouble(), digit)
            val fx = dx.toFloat()
            val fy = dy.toFloat()
            val isActive = digit == activeDigit
            wellPaint.shader = RadialGradient(
                fx, fy + wr * 0.08f, wr * 1.06f,
                if (isActive) {
                    intArrayOf(
                        Color.rgb(0x2B, 0xE5, 0xD2),
                        Color.rgb(0x13, 0x8F, 0x8A),
                        Color.rgb(0x04, 0x3A, 0x3D),
                        Color.rgb(0x01, 0x10, 0x13)
                    )
                } else {
                    intArrayOf(
                        Color.rgb(0x1D, 0xA8, 0xA4),
                        Color.rgb(0x0C, 0x67, 0x69),
                        Color.rgb(0x04, 0x32, 0x35),
                        Color.rgb(0x01, 0x0E, 0x11)
                    )
                },
                floatArrayOf(0f, 0.50f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(fx, fy, wr, wellPaint)

            // Subtle mottled texture dots for authentic enamel depth
            canvas.drawCircle(fx - wr * 0.32f, fy + wr * 0.18f, wr * 0.07f, wellStipplePaint)
            canvas.drawCircle(fx + wr * 0.28f, fy + wr * 0.26f, wr * 0.06f, wellStipplePaint)
            canvas.drawCircle(fx + wr * 0.36f, fy - wr * 0.12f, wr * 0.05f, wellStipplePaint)

            // Glossy curved glass dome sheen on top third
            wellHighlightRect.set(
                fx - wr * 0.72f, fy - wr * 0.88f,
                fx + wr * 0.72f, fy - wr * 0.06f
            )
            wellSheenPaint.shader = LinearGradient(
                fx, wellHighlightRect.top, fx, wellHighlightRect.bottom,
                intArrayOf(
                    Color.argb(if (isActive) 150 else 118, 0xD2, 0xFF, 0xFA),
                    Color.TRANSPARENT
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawOval(wellHighlightRect, wellSheenPaint)
            canvas.drawCircle(fx, fy, wr, wellRimPaint)
        }

        // Subtle clockwise directional guide arc from pressed digit to finger stop
        val d = activeDigit
        if (d != null) {
            val startDeg = RotaryDialGeometry.angleForDigit(d).toFloat()
            val sweepDeg = RotaryDialGeometry.requiredRotationDeg(d).toFloat()
            guidePaint.alpha = if (progressReady) 225 else 115
            canvas.drawArc(guideRect, startDeg, sweepDeg, false, guidePaint)
        }

        // Live pull-progress arc around the center Call dome
        if (progressFraction > 0.01f) {
            canvas.drawArc(arcRect, -90f, 360f, false, arcTrackPaint)
            arcPaint.color = if (progressReady) {
                Color.rgb(0x4B, 0xF5, 0xE2)
            } else {
                Color.rgb(0x16, 0xA8, 0x9F)
            }
            canvas.drawArc(arcRect, -90f, 360f * progressFraction, false, arcPaint)
        }
    }
}

/**
 * Rotating **brushed stainless-steel silver** finger wheel with 10 real
 * circular cutouts punched via [Path.FillType.EVEN_ODD] so the stationary
 * upright white-outlined digits inside the dark-teal wells stay razor-sharp
 * as the brushed metal wheel spins around them.
 */
class RotaryHolesView(context: Context) : View(context) {

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var orbit = 0f
    private var holeRadius = 0f
    private var activeDigit: Char? = null

    private val wheelPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val wheelBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grainLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 0.85f)
        color = Color.argb(40, 255, 255, 255)
    }
    private val grainDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 0.85f)
        color = Color.argb(24, 30, 38, 48)
    }
    private val wheelRimOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.8f)
        color = Color.argb(195, 255, 255, 255)
    }
    private val wheelRimShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.0f)
        color = Color.argb(165, 58, 66, 76)
    }
    private val holeInnerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3.0f)
        color = Color.argb(200, 14, 24, 28)
    }
    private val holeOuterBevel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.8f)
        color = Color.argb(215, 245, 248, 252)
    }
    private val activeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 3.6f)
        color = Color.rgb(0x45, 0xF7, 0xE6)
    }
    private val activeHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 0x45, 0xF7, 0xE6)
    }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.8f)
        color = Color.argb(185, 20, 32, 38)
    }

    fun setActiveDigit(digit: Char?) {
        if (activeDigit == digit) return
        activeDigit = digit
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val pad = UiKit.dpF(context, DialpadFit.PLATE_PAD_DP.toFloat())
        radius = (minOf(w, h) / 2f - pad).coerceAtLeast(0f)
        if (radius <= 0f) return

        val wheelOuter = radius * 0.96f
        val wheelInner = radius * 0.435f
        orbit = radius * DialpadFit.ORBIT_FRACTION.toFloat()
        val spacing = 2f * orbit * sin(Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0)).toFloat()
        holeRadius = spacing * DialpadFit.HOLE_DIAMETER_FRACTION_OF_SPACING.toFloat() / 2f

        wheelPath.reset()
        wheelPath.addCircle(cx, cy, wheelOuter, Path.Direction.CW)
        wheelPath.addCircle(cx, cy, wheelInner, Path.Direction.CW)
        for (digit in RotaryDialGeometry.DIGITS) {
            val (x, y) = RotaryDialGeometry.position(cx.toDouble(), cy.toDouble(), orbit.toDouble(), digit)
            wheelPath.addCircle(x.toFloat(), y.toFloat(), holeRadius * 0.97f, Path.Direction.CW)
        }

        // Authentic machined stainless-steel radial sheen matching the reference photo
        wheelBodyPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                Color.rgb(0x98, 0x9F, 0xA8),
                Color.rgb(0xE8, 0xEC, 0xF0),
                Color.rgb(0xF6, 0xF8, 0xFA),
                Color.rgb(0xB8, 0xBF, 0xC8),
                Color.rgb(0x88, 0x8F, 0x99),
                Color.rgb(0xCA, 0xD0, 0xD8),
                Color.rgb(0xF2, 0xF5, 0xF8),
                Color.rgb(0xB2, 0xB9, 0xC2),
                Color.rgb(0x82, 0x89, 0x93),
                Color.rgb(0xD8, 0xDE, 0xE5),
                Color.rgb(0x98, 0x9F, 0xA8)
            ),
            null
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return

        val wheelOuter = radius * 0.96f
        val wheelInner = radius * 0.435f

        // Solid brushed stainless-steel ring with 10 transparent punched holes
        canvas.drawPath(wheelPath, wheelBodyPaint)

        // Fine radial brushed-metal grain lines clipped strictly to the wheel ring
        canvas.save()
        canvas.clipPath(wheelPath)
        for (i in 0 until 120) {
            val rad = Math.toRadians(i * 3.0)
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            val p = if (i % 2 == 0) grainLightPaint else grainDarkPaint
            canvas.drawLine(
                cx + wheelInner * cosR, cy + wheelInner * sinR,
                cx + wheelOuter * cosR, cy + wheelOuter * sinR,
                p
            )
        }
        canvas.restore()

        // Outer machined rim highlight & bevel shadow
        canvas.drawCircle(cx, cy, wheelOuter, wheelRimShadowPaint)
        canvas.drawCircle(cx, cy, wheelOuter * 0.985f, wheelRimOuterPaint)
        canvas.drawCircle(cx, cy, wheelInner, innerRimPaint)

        // Punched finger-hole inner shadow & bright silver chamfer rim
        for (digit in RotaryDialGeometry.DIGITS) {
            val (x, y) = RotaryDialGeometry.position(cx.toDouble(), cy.toDouble(), orbit.toDouble(), digit)
            val fx = x.toFloat()
            val fy = y.toFloat()
            val r = holeRadius * 0.97f
            if (digit == activeDigit) {
                canvas.drawCircle(fx, fy, r * 1.15f, activeHaloPaint)
                canvas.drawCircle(fx, fy, r * 1.07f, activeRingPaint)
            }
            canvas.drawCircle(fx, fy, r, holeInnerShadow)
            canvas.drawCircle(fx, fy, r * 1.035f, holeOuterBevel)
        }
    }
}

/**
 * Stationary curved brushed-silver metallic finger-stop wedge mounted OVER
 * the rotating wheel edge so dragged holes visibly slide right up to and bump
 * against solid sculpted metal.
 */
class RotaryFingerStopView(context: Context) : View(context) {

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var bumpGlow = 0f

    private val fingerPath = Path()
    private val stopPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stopHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        color = Color.argb(225, 255, 255, 255)
    }
    private val stopStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.6f)
        color = Color.rgb(0x4E, 0x56, 0x62)
    }
    private val stopShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 10, 18, 24)
    }
    private val stopGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun setBumpGlow(glow: Float) {
        val clamped = glow.coerceIn(0f, 1f)
        if (bumpGlow == clamped) return
        bumpGlow = clamped
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val pad = UiKit.dpF(context, DialpadFit.PLATE_PAD_DP.toFloat())
        radius = (minOf(w, h) / 2f - pad).coerceAtLeast(0f)
        if (radius <= 0f) return

        // Sculpted curved crescent/hook wedge matching the screenshot's finger stop
        val outerR = radius * 0.96f
        val tipX = cx + radius * 0.50f
        val tipY = cy - radius * 0.08f
        val topX = cx + outerR
        val topY = cy - radius * 0.14f
        val botX = cx + radius * 0.90f
        val botY = cy + radius * 0.20f

        fingerPath.reset()
        fingerPath.moveTo(tipX, tipY)
        fingerPath.quadTo(cx + radius * 0.72f, cy - radius * 0.04f, topX, topY)
        fingerPath.quadTo(cx + radius * 0.98f, cy + radius * 0.05f, botX, botY)
        fingerPath.quadTo(cx + radius * 0.66f, cy + radius * 0.10f, tipX, tipY)
        fingerPath.close()

        stopPaint.shader = LinearGradient(
            tipX, topY, botX, botY,
            intArrayOf(
                Color.rgb(0xF6, 0xF8, 0xFA),
                Color.rgb(0xC9, 0xCF, 0xD7),
                Color.rgb(0x8D, 0x95, 0xA0),
                Color.rgb(0xE2, 0xE6, 0xEC)
            ),
            floatArrayOf(0f, 0.38f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        stopGlowPaint.shader = RadialGradient(
            tipX + radius * 0.14f, cy, radius * 0.28f,
            intArrayOf(Color.argb(195, 69, 247, 230), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return
        canvas.save()
        canvas.rotate(RotaryDialGeometry.STOP_DEG.toFloat(), cx, cy)
        if (bumpGlow > 0.01f) {
            stopGlowPaint.alpha = (bumpGlow * 235).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx + radius * 0.62f, cy, radius * 0.28f, stopGlowPaint)
        }
        canvas.translate(UiKit.dpF(context, 1.5f), UiKit.dpF(context, 3f))
        canvas.drawPath(fingerPath, stopShadow)
        canvas.translate(-UiKit.dpF(context, 1.5f), -UiKit.dpF(context, 3f))
        canvas.drawPath(fingerPath, stopPaint)
        canvas.drawPath(fingerPath, stopStroke)
        canvas.drawPath(fingerPath, stopHighlight)
        canvas.restore()
    }
}

/**
 * Analog rotary dial pad with:
 * - Stationary upright digits framed beneath a rotating brushed-teal finger
 *   wheel with real punched circular cutouts.
 * - Frame-accurate [Choreographer] physics engine ([RotarySpringPhysics])
 *   with centrifugal governor pacing, velocity carry-over on release,
 *   elastic finger-stop bump, and damped rest-stop settle bounce.
 * - Tightly synchronized low-latency sounds: speed-reactive forward ratchet
 *   clicks, metallic stop clack, even governor return pulse ticks, latch
 *   rest-stop clack, DTMF confirmation tone, and center Call chime.
 * - Interactive embedded **center Call trigger** inside a brushed chrome
 *   bezel dome, replacing the bottom Call button in Analog mode.
 */
class RotaryDialPadView(
    context: Context,
    private val onDigit: (String) -> Unit,
    private val soundPlayer: DialSoundPlayer,
    private val onCall: () -> Unit = {}
) : FrameLayout(context) {

    private val discView = RotaryDiscView(context)
    private val digitsLayer = FrameLayout(context)
    private val holesView = RotaryHolesView(context)
    private val rotor = FrameLayout(context)
    private val fingerStopView = RotaryFingerStopView(context)
    private val digitViews = LinkedHashMap<Char, RotaryDigitView>()
    private val haptics = RotaryHaptics(this)

    // Embedded stationary center Call trigger assembly
    private val centerGlowRing = View(context)
    private val centerBezelRing = View(context)
    private val centerTapFlash = View(context)
    private val centerCallButton = LinearLayout(context)
    private val centerCallIcon = RetroHandsetView(context)
    private val centerCallLabel = TextView(context)
    private val centerDomeDrawable = CenterDomeDrawable { callReady }

    // Physics + frame loop state
    private val physics = RotarySpringPhysics()
    private val velocityEstimator = AngularVelocityEstimator()
    private var choreographerRunning = false
    private var lastFrameNanos = 0L
    private var pendingReturnDigit: Char? = null
    private var lastReturnHapticMs = 0L

    // Finger-stop bump driven inside the same frame loop (never fights drag)
    private var stopBumpStartNanos = 0L
    private var stopBumpImpactRatio = 0f
    private var stopBumpActive = false

    private var pulseAnimator: ObjectAnimator? = null
    private var tapFlashAnimator: ValueAnimator? = null

    private var callReady = false
    private var dragDigit: Char? = null
    private var dragRotationDeg = 0.0
    private var lastPointerAngleDeg = 0.0
    private var lastTickBucket = -1
    private var hitStopThisDrag = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!choreographerRunning) return
            val dtSec = if (lastFrameNanos == 0L) {
                0.016
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).coerceIn(0.0, RotarySpringPhysics.MAX_DT_SEC)
            }
            lastFrameNanos = frameTimeNanos

            var keepRunning = false

            if (dragDigit != null && stopBumpActive) {
                val elapsedSec = (frameTimeNanos - stopBumpStartNanos) / 1_000_000_000.0
                val bumpOffset = RotarySpringPhysics.stopBumpOffsetDeg(elapsedSec, stopBumpImpactRatio)
                val glow = (1.0 - elapsedSec / 0.28).toFloat().coerceIn(0f, 1f)
                fingerStopView.setBumpGlow(glow)
                rotor.rotation = (dragRotationDeg + bumpOffset).toFloat()
                if (elapsedSec < 0.28) {
                    keepRunning = true
                } else {
                    stopBumpActive = false
                    fingerStopView.setBumpGlow(0f)
                    rotor.rotation = dragRotationDeg.toFloat()
                }
            } else if (physics.isRunning) {
                val result = physics.step(dtSec)
                rotor.rotation = result.angleDeg.toFloat()

                val progress = physics.progressFraction()
                val speed = physics.speedRatio()
                discView.setDragFeedback(progress * 0.85f, pendingReturnDigit != null, pendingReturnDigit)

                // Track wheel speed dynamically with the seamless reference return loop.
                if (soundPlayer.isReturnLoopPlaying()) {
                    soundPlayer.updateReturnLoop(progress, speed)
                }

                // Emit crisp mechanical vibration per crossed 15-degree notch;
                // only fall back to per-tick sound if the seamless loop isn't active.
                if (result.crossedClickBuckets.isNotEmpty()) {
                    val nowMs = SystemClock.uptimeMillis()
                    if (!soundPlayer.isReturnLoopPlaying()) {
                        for (i in result.crossedClickBuckets.indices) {
                            soundPlayer.playReturnTick(progress, speed)
                        }
                    }
                    if (nowMs - lastReturnHapticMs >= 25L) {
                        lastReturnHapticMs = nowMs
                        haptics.tickReturn(progress, speed)
                    }
                }

                if (result.hitRestStop) {
                    soundPlayer.stopReturnLoop()
                    soundPlayer.playRestClack(result.impactIntensity)
                    haptics.restClack(result.impactIntensity)
                }

                if (result.settled) {
                    soundPlayer.stopReturnLoop()
                    val digit = pendingReturnDigit
                    pendingReturnDigit = null
                    rotor.rotation = 0f
                    discView.setDragFeedback(0f, false, null)
                    holesView.setActiveDigit(null)
                    updateDigitInk(null)
                    restoreCenterCallEmphasis()
                    if (digit != null) {
                        soundPlayer.playKeyTone(digit)
                        onDigit(digit.toString())
                    }
                } else {
                    keepRunning = true
                }
            }

            if (keepRunning) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                choreographerRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false
        contentDescription = "قرص دوّار، اسحب الرقم مع عقارب الساعة حتى مسند الإصبع ثم ارفع إصبعك، واضغط وسط القرص للاتصال"

        // Layer 1: Stationary vintage enamel plate
        addView(
            discView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Layer 2: Stationary upright white-outlined digits inside glossy dark-teal wells
        digitsLayer.clipChildren = false
        digitsLayer.clipToPadding = false
        for (digit in RotaryDialGeometry.DIGITS) {
            val key = RotaryDigitView(context, digit).apply {
                isClickable = true
                isFocusable = true
                isLongClickable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = "رقم $digit"
                // Accessibility / keyboard activation path; touch drags are intercepted.
                setOnClickListener {
                    haptics.tickForward()
                    soundPlayer.playKeyTone(digit)
                    onDigit(digit.toString())
                }
                if (digit == '0') {
                    setOnLongClickListener {
                        haptics.stopImpact(0.6f)
                        soundPlayer.playKeyTone('+')
                        onDigit("+")
                        true
                    }
                }
            }
            digitViews[digit] = key
            digitsLayer.addView(key, LayoutParams(0, 0))
        }
        addView(
            digitsLayer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Layer 3: Rotating brushed-teal wheel with punched circular cutouts
        rotor.clipChildren = false
        rotor.clipToPadding = false
        rotor.addView(
            holesView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        addView(
            rotor,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Layer 4: Stationary chrome finger-stop wedge resting OVER the wheel
        addView(
            fingerStopView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Layer 5: Embedded center Call trigger (glow + silver bezel + flash + glossy dark-teal dome)
        centerGlowRing.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(95, 0x45, 0xF7, 0xE6))
            }
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(centerGlowRing, LayoutParams(0, 0))

        centerBezelRing.apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.rgb(0x02, 0x10, 0x13),
                    Color.rgb(0x28, 0x35, 0x3C),
                    Color.rgb(0x02, 0x10, 0x13)
                )
            ).apply {
                shape = GradientDrawable.OVAL
            }
            elevation = UiKit.dpF(context, 4f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(centerBezelRing, LayoutParams(0, 0))

        centerTapFlash.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(UiKit.dp(context, 3).coerceAtLeast(2), Color.argb(225, 0x8F, 0xFF, 0xF4))
                setColor(Color.TRANSPARENT)
            }
            alpha = 0f
            elevation = UiKit.dpF(context, 7f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(centerTapFlash, LayoutParams(0, 0))

        centerCallButton.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = UiKit.dpF(context, 6f)
            contentDescription = "اتصال بالرقم المكتوب"
            centerCallLabel.apply {
                text = "اتصال"
                textSize = 11.5f
                typeface = UiKit.arabic(context, bold = true)
                setTextColor(Color.rgb(0xB8, 0xFF, 0xF7))
                gravity = Gravity.CENTER
                includeFontPadding = false
                setShadowLayer(4f, 0f, 1.5f, Color.argb(200, 0, 12, 14))
            }
            addView(centerCallIcon, LinearLayout.LayoutParams(UiKit.dp(context, 64), UiKit.dp(context, 64)))
            addView(
                centerCallLabel,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = -UiKit.dp(context, 2) }
            )
            background = centerDomeDrawable
            updateCenterAppearance()

            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().scaleX(0.91f).scaleY(0.91f).setDuration(85).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate()
                            .scaleX(1f).scaleY(1f)
                            .setInterpolator(OvershootInterpolator(2.2f))
                            .setDuration(240)
                            .start()
                    }
                }
                false
            }
            setOnClickListener {
                UiKit.tapHaptic(it)
                soundPlayer.playCallButtonClick()
                triggerCenterTapFlash()
                onCall()
            }
        }
        addView(centerCallButton, LayoutParams(0, 0))
    }

    private fun startFrameLoop() {
        if (choreographerRunning) return
        choreographerRunning = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (!choreographerRunning) return
        choreographerRunning = false
        lastFrameNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    /** Cancels active rotary animations cleanly (e.g., when switching modes). */
    fun cancelAnimation() {
        stopFrameLoop()
        soundPlayer.stopReturnLoop()
        physics.reset()
        stopBumpActive = false
        pendingReturnDigit = null
        dragDigit = null
        dragRotationDeg = 0.0
        rotor.rotation = 0f
        rotor.elevation = 0f
        holesView.setActiveDigit(null)
        fingerStopView.setBumpGlow(0f)
        discView.setDragFeedback(0f, false, null)
        updateDigitInk(null)
        restoreCenterCallEmphasis()
    }

    /** Highlights the center Call dome and pulses smoothly when a dialable number is entered. */
    fun setCallReady(ready: Boolean) {
        if (callReady == ready) return
        callReady = ready
        updateCenterAppearance()
        if (ready && isAttachedToWindow) {
            centerCallButton.animate()
                .scaleX(1.06f).scaleY(1.06f)
                .setDuration(140L)
                .withEndAction {
                    centerCallButton.animate()
                        .scaleX(1f).scaleY(1f)
                        .setInterpolator(OvershootInterpolator(1.8f))
                        .setDuration(220L)
                        .start()
                }
                .start()
            startReadyPulse()
        } else {
            stopReadyPulse()
        }
    }

    private fun updateCenterAppearance() {
        centerDomeDrawable.invalidateSelf()
        centerCallIcon.setCallReady(callReady)
        centerCallLabel.setTextColor(if (callReady) Color.WHITE else Color.rgb(0x9E, 0xF7, 0xEE))
    }

    private fun triggerCenterTapFlash() {
        tapFlashAnimator?.cancel()
        tapFlashAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val s = 0.96f + t * 0.28f
                centerTapFlash.scaleX = s
                centerTapFlash.scaleY = s
                centerTapFlash.alpha = (1f - t) * 0.9f
            }
            start()
        }
    }

    private fun dimCenterCallForDrag() {
        centerCallButton.animate().alpha(0.88f).scaleX(0.96f).scaleY(0.96f).setDuration(120L).start()
    }

    private fun restoreCenterCallEmphasis() {
        centerCallButton.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180L).start()
    }

    private fun startReadyPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            centerGlowRing,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.22f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.22f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.85f, 0f)
        ).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopReadyPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        centerGlowRing.alpha = 0f
        centerGlowRing.scaleX = 1f
        centerGlowRing.scaleY = 1f
    }

    private fun updateDigitInk(active: Char?) {
        for ((d, view) in digitViews) {
            val isActive = d == active
            view.setDigitActive(isActive)
            view.animate()
                .scaleX(if (isActive) 1.12f else 1f)
                .scaleY(if (isActive) 1.12f else 1f)
                .setDuration(if (isActive) 90L else 140L)
                .start()
        }
    }

    private fun plateRadiusPx(): Double {
        val pad = UiKit.dpF(context, DialpadFit.PLATE_PAD_DP.toFloat()).toDouble()
        return (minOf(width, height) / 2.0 - pad).coerceAtLeast(0.0)
    }

    private fun centerRadiusPx(): Double = plateRadiusPx() * 0.395
    private fun centerX() = width / 2.0
    private fun centerY() = height / 2.0
    private fun orbitRadiusPx(): Double = plateRadiusPx() * DialpadFit.ORBIT_FRACTION

    private fun keySizePx(): Int {
        val orbit = orbitRadiusPx()
        val spacingPx = 2.0 * orbit * sin(Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0))
        val diameterPx = spacingPx * DialpadFit.HOLE_DIAMETER_FRACTION_OF_SPACING
        return diameterPx.toInt().coerceAtLeast(1)
    }

    private fun pointerAngleDeg(x: Float, y: Float): Double =
        RotaryDialGeometry.normalize(
            Math.toDegrees(atan2((y - centerY()).toDouble(), (x - centerX()).toDouble()))
        )

    private fun isInsideCenterCallButton(x: Float, y: Float): Boolean {
        if (width == 0 || height == 0) return false
        return hypot(x - centerX(), y - centerY()) <= centerRadiusPx() * 1.04
    }

    private fun digitAt(x: Float, y: Float): Char? {
        if (width == 0 || height == 0) return null
        val dist = hypot(x - centerX(), y - centerY())
        if (dist <= centerRadiusPx() * 1.04) return null
        val orbit = orbitRadiusPx()
        val halfKey = keySizePx() / 2.0
        if (dist < orbit - halfKey * DialpadFit.TOUCH_HIT_FACTOR ||
            dist > orbit + halfKey * DialpadFit.TOUCH_HIT_FACTOR
        ) return null
        val digit = RotaryDialGeometry.digitForAngle(pointerAngleDeg(x, y)) ?: return null
        val (hx, hy) = RotaryDialGeometry.position(centerX(), centerY(), orbit, digit)
        return if (hypot(x - hx, y - hy) <= halfKey * DialpadFit.TOUCH_HIT_FACTOR) digit else null
    }

    private fun triggerStopBump(impactSpeedDegPerSec: Double) {
        val ratio = (abs(impactSpeedDegPerSec) / 520.0).toFloat().coerceIn(0.25f, 1f)
        soundPlayer.playStopThud(ratio)
        haptics.stopImpact(ratio)
        stopBumpImpactRatio = ratio
        stopBumpStartNanos = System.nanoTime()
        stopBumpActive = true
        fingerStopView.setBumpGlow(1f)
        startFrameLoop()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) return false
        // Always let taps on the embedded center Call dome pass right through.
        if (isInsideCenterCallButton(ev.x, ev.y)) return false

        // Allow catching the wheel mid-return without losing a completed digit.
        val interruptedAngle = if (physics.isRunning) physics.angleDeg else 0.0
        val baseAngle = if (interruptedAngle > 4.0) interruptedAngle else 0.0
        val digit = digitAt(ev.x, ev.y) ?: return false

        if (pendingReturnDigit != null) {
            val committed = pendingReturnDigit!!
            pendingReturnDigit = null
            soundPlayer.playKeyTone(committed)
            onDigit(committed.toString())
        }
        physics.reset()
        soundPlayer.stopReturnLoop()
        stopBumpActive = false
        stopFrameLoop()

        soundPlayer.warmup()
        velocityEstimator.reset()
        dragDigit = digit
        dragRotationDeg = RotaryDialGeometry.clampedRotationDeg(digit, baseAngle)
        hitStopThisDrag = false
        lastPointerAngleDeg = pointerAngleDeg(ev.x, ev.y)
        lastTickBucket = DialSoundLogic.clickBucket(dragRotationDeg)
        rotor.rotation = dragRotationDeg.toFloat()
        rotor.elevation = UiKit.dpF(context, 4f)
        holesView.setActiveDigit(digit)
        updateDigitInk(digit)
        dimCenterCallForDrag()
        discView.setDragFeedback(
            (dragRotationDeg / RotaryDialGeometry.requiredRotationDeg(digit)).toFloat(),
            RotaryDialGeometry.isCompleted(digit, dragRotationDeg),
            digit
        )
        haptics.tickForward()
        soundPlayer.playClick(0.35f)
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val digit = dragDigit ?: return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val angle = pointerAngleDeg(ev.x, ev.y)
                val delta = RotaryDialGeometry.signedDeltaDeg(lastPointerAngleDeg, angle)
                lastPointerAngleDeg = angle
                if (abs(delta) > 65.0) return true

                velocityEstimator.addSample(ev.eventTime, delta)
                val speedDegPerSec = velocityEstimator.estimateVelocityDegPerSec(ev.eventTime)
                val speedRatio = (abs(speedDegPerSec) / 520.0).toFloat().coerceIn(0f, 1f)

                val required = RotaryDialGeometry.requiredRotationDeg(digit)
                val nextDeg = RotaryDialGeometry.clampedRotationDeg(digit, dragRotationDeg + delta)
                val moved = abs(nextDeg - dragRotationDeg) > 0.01
                dragRotationDeg = nextDeg
                if (moved) {
                    val bumpOffset = if (stopBumpActive) {
                        val elapsedSec = (System.nanoTime() - stopBumpStartNanos) / 1_000_000_000.0
                        RotarySpringPhysics.stopBumpOffsetDeg(elapsedSec, stopBumpImpactRatio)
                    } else 0.0
                    rotor.rotation = (dragRotationDeg + bumpOffset).toFloat()
                }

                val progress = if (required > 0.0) (dragRotationDeg / required).toFloat() else 0f
                val ready = RotaryDialGeometry.isCompleted(digit, dragRotationDeg)
                discView.setDragFeedback(progress, ready, digit)

                // Speed-reactive ratchet click synced to each crossed 15-degree notch.
                val bucket = DialSoundLogic.clickBucket(dragRotationDeg)
                if (bucket != lastTickBucket) {
                    lastTickBucket = bucket
                    soundPlayer.playClick(speedRatio)
                    haptics.tickForward()
                }

                // Authentic elastic bump when the dragged hole strikes the chrome stop.
                if (dragRotationDeg >= required - 1.5 && !hitStopThisDrag) {
                    hitStopThisDrag = true
                    triggerStopBump(speedDegPerSec)
                } else if (dragRotationDeg < required - 8.0) {
                    hitStopThisDrag = false
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val enter = RotaryDialGeometry.shouldEnterOnRelease(digit, dragRotationDeg)
                val releaseVel = velocityEstimator.estimateVelocityDegPerSec(ev.eventTime)
                finishDrag(returnDigit = if (enter) digit else null, releaseVelocityDegPerSec = releaseVel)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                finishDrag(returnDigit = null, releaseVelocityDegPerSec = 0.0)
                return true
            }
        }
        return true
    }

    private fun finishDrag(returnDigit: Char?, releaseVelocityDegPerSec: Double) {
        val from = dragRotationDeg
        dragDigit = null
        dragRotationDeg = 0.0
        hitStopThisDrag = false
        stopBumpActive = false
        rotor.elevation = 0f
        fingerStopView.setBumpGlow(0f)

        if (from <= 0.5) {
            rotor.rotation = 0f
            discView.setDragFeedback(0f, false, null)
            holesView.setActiveDigit(null)
            updateDigitInk(null)
            restoreCenterCallEmphasis()
            if (returnDigit != null) {
                soundPlayer.playKeyTone(returnDigit)
                onDigit(returnDigit.toString())
            }
            return
        }

        pendingReturnDigit = returnDigit
        lastReturnHapticMs = 0L
        physics.startReturn(from, releaseVelocityDegPerSec)
        // Start the seamless reference rotary return-spin sound immediately on lift-off
        if (from > 10.0) {
            val releaseProgress = (from / 280.0).toFloat().coerceIn(0.25f, 1f)
            soundPlayer.startReturnLoop(speedRatio = 0.85f)
            haptics.springRelease(releaseProgress)
        }
        startFrameLoop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        soundPlayer.warmup()
        if (callReady) startReadyPulse()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        soundPlayer.stopReturnLoop()
        physics.reset()
        stopBumpActive = false
        pendingReturnDigit = null
        tapFlashAnimator?.cancel()
        tapFlashAnimator = null
        stopReadyPulse()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rotor.pivotX = w / 2f
        rotor.pivotY = h / 2f
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = width
        val h = height
        if (w == 0 || h == 0) return

        rotor.pivotX = w / 2f
        rotor.pivotY = h / 2f
        val cx = w / 2.0
        val cy = h / 2.0
        val orbit = orbitRadiusPx()
        val keySize = keySizePx()
        val density = resources.displayMetrics.density.takeIf { it > 0f } ?: 1f

        for ((digit, key) in digitViews) {
            val (x, y) = RotaryDialGeometry.position(cx, cy, orbit, digit)
            val half = keySize / 2
            key.layout(
                (x - half).toInt(), (y - half).toInt(),
                (x + half).toInt(), (y + half).toInt()
            )
        }

        // Lay out center Call dome, dark recessed collar, tap flash, and glow halo
        val cRadius = centerRadiusPx().toInt()
        val cSize = (cRadius * 2).coerceAtLeast(UiKit.dp(context, 72))
        val cHalf = cSize / 2
        centerCallButton.layout(
            (cx - cHalf).toInt(), (cy - cHalf).toInt(),
            (cx + cHalf).toInt(), (cy + cHalf).toInt()
        )
        val bezelHalf = cHalf + UiKit.dp(context, 4)
        centerBezelRing.layout(
            (cx - bezelHalf).toInt(), (cy - bezelHalf).toInt(),
            (cx + bezelHalf).toInt(), (cy + bezelHalf).toInt()
        )
        val flashHalf = (cHalf * 1.04f).toInt()
        centerTapFlash.layout(
            (cx - flashHalf).toInt(), (cy - flashHalf).toInt(),
            (cx + flashHalf).toInt(), (cy + flashHalf).toInt()
        )
        val glowHalf = (cHalf * 1.15f).toInt()
        centerGlowRing.layout(
            (cx - glowHalf).toInt(), (cy - glowHalf).toInt(),
            (cx + glowHalf).toInt(), (cy + glowHalf).toInt()
        )
        val iconPx = (cSize * 0.60f).toInt().coerceIn(UiKit.dp(context, 42), UiKit.dp(context, 92))
        centerCallIcon.layoutParams = (centerCallIcon.layoutParams as LinearLayout.LayoutParams).apply {
            width = iconPx
            height = iconPx
        }
        centerCallLabel.textSize = ((cSize / density) * 0.115f).coerceIn(10f, 14f)
    }
}
