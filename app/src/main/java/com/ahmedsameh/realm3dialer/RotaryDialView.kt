package com.ahmedsameh.realm3dialer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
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
 * your finger, and the wheel springs back; the digit is entered only when
 * the return completes (within [COMPLETE_TOLERANCE_DEG] of the stop).
 * Lifting early cancels cleanly and never enters a wrong digit.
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
        val d = kotlin.math.abs(normalize(a) - normalize(b))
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
 * space actually left after the fixed chrome (number field, SIM chip, call
 * row, bottom navigation), so the whole pad fits short screens with no
 * scrolling and the call button never falls below the fold.
 */
object DialpadFit {
    const val MIN_DISC_DP = 176.0
    const val MAX_DISC_DP = 360.0

    /** Height of the * / # / + row under the disc, margins included. */
    const val EXTRA_ROW_DP = 62.0

    /**
     * Fixed height permanently reserved for the suggestion pills (T9 match,
     * add-to-contacts and clipboard paste). The pills live in a strip of
     * exactly this height inside the dialpad column, so showing or hiding
     * any of them never changes the weighted keypad area and therefore
     * never changes the disc size. At most two pills show at once: the
     * clipboard pill (empty field), or match + save-contact together
     * (2dp top + 48dp + 4/6dp bottom each = 56dp per pill).
     */
    const val SUGGESTIONS_ZONE_DP = 112.0

    /** Horizontal panel padding (18dp each side in MainActivity). */
    const val PANEL_HORIZONTAL_PADDING_DP = 36.0

    /** Plate padding between the disc edge and its drawn radius. */
    const val PLATE_PAD_DP = 6.0

    /** Orbit radius as a fraction of the plate radius. */
    const val ORBIT_FRACTION = 0.74

    /**
     * Hole diameter as a fraction of the neighbouring-hole centre spacing.
     * Below 1.0 by construction, so adjacent holes always keep a visible
     * gap at every permitted disc size, including the minimum.
     */
    const val HOLE_DIAMETER_FRACTION_OF_SPACING = 0.80

    /**
     * Touch grab radius as a multiple of the visual hole radius. The grab
     * area is deliberately wider than the painted hole (the nearest-angle
     * lookup disambiguates neighbours), which keeps small discs usable
     * without oversized overlapping hole views.
     */
    const val TOUCH_HIT_FACTOR = 1.6

    fun discSizeDp(availableWidthDp: Double, availableHeightDp: Double): Double {
        val byHeight = availableHeightDp - EXTRA_ROW_DP
        return minOf(availableWidthDp, byHeight).coerceIn(MIN_DISC_DP, MAX_DISC_DP)
    }

    /**
     * Stable disc size for a given screen: derived only from the screen
     * width/height, the panel padding and the fixed chrome budget.
     * [fixedChromeDp] must always include [SUGGESTIONS_ZONE_DP] (the
     * reserved suggestions strip), so the result is identical for every
     * transient state (empty field, short/long number, match pill,
     * save-contact pill or clipboard suggestion showing or not).
     */
    fun stableDiscSizeDp(
        screenWidthDp: Double,
        screenHeightDp: Double,
        fixedChromeDp: Double
    ): Double {
        val keysHeightDp = remainingForKeysDp(screenHeightDp, fixedChromeDp)
        return discSizeDp(screenWidthDp - PANEL_HORIZONTAL_PADDING_DP, keysHeightDp)
    }

    /** Vertical space the rotary block needs for a given disc size. */
    fun rotaryBlockHeightDp(discSizeDp: Double): Double = discSizeDp + EXTRA_ROW_DP

    /** Space left for the keypad area once fixed chrome is subtracted. */
    fun remainingForKeysDp(totalHeightDp: Double, fixedChromeDp: Double): Double =
        (totalHeightDp - fixedChromeDp).coerceAtLeast(0.0)

    fun fitsWithoutScroll(neededHeightDp: Double, availableHeightDp: Double): Boolean =
        neededHeightDp <= availableHeightDp

    /** Orbit radius (hole centres) for a disc diameter, in dp. */
    fun orbitRadiusDp(discSizeDp: Double): Double =
        ((discSizeDp / 2.0) - PLATE_PAD_DP).coerceAtLeast(0.0) * ORBIT_FRACTION

    /** Centre-to-centre spacing of neighbouring holes, in dp. */
    fun adjacentHoleSpacingDp(discSizeDp: Double): Double {
        val halfStepRad = Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0)
        return 2.0 * orbitRadiusDp(discSizeDp) * sin(halfStepRad)
    }

    /** Painted hole diameter, in dp: always below the centre spacing. */
    fun holeDiameterDp(discSizeDp: Double): Double =
        adjacentHoleSpacingDp(discSizeDp) * HOLE_DIAMETER_FRACTION_OF_SPACING

    /** Visible metal gap between neighbouring holes, in dp (always > 0). */
    fun holeGapDp(discSizeDp: Double): Double =
        adjacentHoleSpacingDp(discSizeDp) - holeDiameterDp(discSizeDp)
}

/** Fixed plate: silver disc, finger stop and teal center. Never rotates. */
class RotaryDiscView(context: Context) : View(context) {

    private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        color = Color.argb(120, 70, 82, 94)
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handsetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(0x8F, 0xE8, 0xD6)
    }
    private val stopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xC7, 0xD0, 0xD8)
    }
    private val stopStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        color = Color.rgb(0x6E, 0x7B, 0x87)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val pad = UiKit.dpF(context, 6f)
        val radius = (minOf(width, height) / 2f - pad).coerceAtLeast(0f)
        if (radius <= 0f) return

        platePaint.shader = RadialGradient(
            cx - radius * 0.35f, cy - radius * 0.35f, radius * 1.25f,
            intArrayOf(
                Color.rgb(0xF2, 0xF5, 0xF8),
                Color.rgb(0xC3, 0xCC, 0xD6),
                Color.rgb(0xE6, 0xEB, 0xF0),
                Color.rgb(0x98, 0xA4, 0xB0)
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, platePaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)
        canvas.drawCircle(cx, cy, radius * 0.90f, ringPaint)

        // Finger-stop wedge in the south-east gap (between 0 and 1), fixed.
        canvas.save()
        canvas.rotate(RotaryDialGeometry.STOP_DEG.toFloat(), cx, cy)
        val stopLeft = cx + radius * 0.62f
        val stopTop = cy - radius * 0.075f
        val stopRight = cx + radius * 0.94f
        val stopBottom = cy + radius * 0.075f
        val corner = radius * 0.06f
        val fingerPath = Path().apply {
            moveTo(stopLeft, stopTop)
            lineTo(stopRight - corner, stopTop)
            quadTo(stopRight, stopTop, stopRight, stopTop + corner)
            lineTo(stopRight, stopBottom - corner)
            quadTo(stopRight, stopBottom, stopRight - corner, stopBottom)
            lineTo(stopLeft, stopBottom)
            close()
        }
        canvas.drawPath(fingerPath, stopPaint)
        canvas.drawPath(fingerPath, stopStroke)
        canvas.restore()

        // Teal center with an original handset glyph; fixed like a real card.
        val centerRadius = radius * 0.36f
        centerPaint.shader = RadialGradient(
            cx - centerRadius * 0.3f, cy - centerRadius * 0.3f, centerRadius * 1.3f,
            intArrayOf(Color.rgb(0x15, 0x7A, 0x70), Color.rgb(0x06, 0x3B, 0x38)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, centerRadius, centerPaint)
        canvas.drawCircle(cx, cy, centerRadius, ringPaint)

        handsetPaint.strokeWidth = centerRadius * 0.34f
        val handsetPath = Path().apply {
            moveTo(cx - centerRadius * 0.52f, cy - centerRadius * 0.42f)
            quadTo(
                cx - centerRadius * 0.05f, cy + centerRadius * 0.52f,
                cx + centerRadius * 0.50f, cy + centerRadius * 0.40f
            )
        }
        canvas.drawPath(handsetPath, handsetPaint)
        val earPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x8F, 0xE8, 0xD6) }
        canvas.drawCircle(cx - centerRadius * 0.52f, cy - centerRadius * 0.42f, centerRadius * 0.30f, earPaint)
        canvas.drawCircle(cx + centerRadius * 0.50f, cy + centerRadius * 0.40f, centerRadius * 0.30f, earPaint)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x06, 0x3B, 0x38) }
        canvas.drawCircle(cx - centerRadius * 0.52f, cy - centerRadius * 0.42f, centerRadius * 0.10f, dotPaint)
        canvas.drawCircle(cx + centerRadius * 0.50f, cy + centerRadius * 0.40f, centerRadius * 0.10f, dotPaint)
    }
}

/** Digit-hole outlines that rotate with the wheel. */
class RotaryHolesView(context: Context) : View(context) {

    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        color = Color.argb(90, 40, 50, 60)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2.0
        val cy = height / 2.0
        val pad = UiKit.dpF(context, 6f).toDouble()
        val radius = (minOf(width, height) / 2.0 - pad).coerceAtLeast(0.0)
        if (radius <= 0.0) return
        val orbit = radius * 0.74
        val spacingPx = 2.0 * orbit * sin(Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0))
        val holeRadius = (spacingPx * DialpadFit.HOLE_DIAMETER_FRACTION_OF_SPACING / 2.0).toFloat()
        for (digit in RotaryDialGeometry.DIGITS) {
            val (x, y) = RotaryDialGeometry.position(cx, cy, orbit, digit)
            canvas.drawCircle(x.toFloat(), y.toFloat(), holeRadius, holePaint)
        }
    }
}

/**
 * Analog rotary dial pad with a real drag gesture: press a digit hole,
 * drag clockwise until the digit reaches the finger stop, lift, and the
 * wheel springs back; the digit enters through [onDigit] only when the
 * return completes. Releasing early cancels with no digit entered.
 * A plain touch tap does not enter a digit. The digit buttons stay real,
 * focusable views so TalkBack / switch / keyboard activation (ACTION_CLICK,
 * which bypasses touch dispatch) still enters the digit for accessibility;
 * long-pressing 0 activates "+" the same way. All artwork is drawn in code.
 */
class RotaryDialPadView(
    context: Context,
    private val onDigit: (String) -> Unit,
    private val soundPlayer: DialSoundPlayer
) : FrameLayout(context) {

    private val digitViews = LinkedHashMap<Char, TextView>()
    private val rotor = FrameLayout(context)
    private var returnAnimator: ValueAnimator? = null

    private var dragDigit: Char? = null
    private var dragRotationDeg = 0.0
    private var lastPointerAngleDeg = 0.0
    private var lastTickBucket = -1

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        contentDescription = "قرص دوّار، اسحب الرقم مع عقارب الساعة حتى مسند الإصبع ثم ارفع إصبعك"
        addView(
            RotaryDiscView(context),
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        rotor.addView(
            RotaryHolesView(context),
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        addView(
            rotor,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val holeFill = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.rgb(0x0B, 0x4F, 0x4A))
            setStroke(
                UiKit.dp(context, 2).coerceAtLeast(1),
                Color.rgb(0xD7, 0xDE, 0xE5)
            )
        }
        for (digit in RotaryDialGeometry.DIGITS) {
            val key = TextView(context).apply {
                text = digit.toString()
                textSize = 23f
                typeface = UiKit.numeric(context, bold = true)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                setTextColor(Color.WHITE)
                background = holeFill.constantState?.newDrawable()?.mutate()
                isClickable = true
                isFocusable = true
                isLongClickable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = "رقم $digit"
                // Accessibility / keyboard activation path only: touch taps
                // are intercepted above for the rotary drag, so a normal
                // tap never reaches this listener as a touch event.
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    soundPlayer.playKeyTone(digit)
                    onDigit(digit.toString())
                }
                if (digit == '0') {
                    setOnLongClickListener {
                        UiKit.tapHaptic(it)
                        soundPlayer.playKeyTone('+')
                        onDigit("+")
                        true
                    }
                }
            }
            digitViews[digit] = key
            rotor.addView(key, LayoutParams(0, 0))
        }
    }

    private fun centerX() = width / 2.0
    private fun centerY() = height / 2.0

    private fun orbitRadiusPx(): Double {
        val pad = UiKit.dp(context, 6).toDouble()
        return ((minOf(width, height) / 2.0 - pad).coerceAtLeast(0.0)) * 0.74
    }

    /**
     * Visual hole size: a fixed fraction of the neighbouring-centre
     * spacing, so holes keep a clear gap at every disc size. There is
     * deliberately no 48dp floor here: forcing one at the minimum disc
     * size made the hole views overlap each other. Grabbing stays easy
     * because [digitAt] accepts a wider radius than the painted hole.
     */
    private fun keySizePx(): Int {
        val pad = UiKit.dp(context, 6).toDouble()
        val radius = (minOf(width, height) / 2.0 - pad).coerceAtLeast(0.0)
        val orbit = radius * DialpadFit.ORBIT_FRACTION
        val spacingPx = 2.0 * orbit * sin(Math.toRadians(abs(RotaryDialGeometry.STEP_DEG) / 2.0))
        val diameterPx = spacingPx * DialpadFit.HOLE_DIAMETER_FRACTION_OF_SPACING
        return diameterPx.toInt().coerceAtLeast(1)
    }

    private fun pointerAngleDeg(x: Float, y: Float): Double =
        RotaryDialGeometry.normalize(Math.toDegrees(atan2((y - centerY()).toDouble(), (x - centerX()).toDouble())))

    private fun digitAt(x: Float, y: Float): Char? {
        if (width == 0 || height == 0) return null
        val dx = x - centerX()
        val dy = y - centerY()
        val dist = hypot(dx, dy)
        val orbit = orbitRadiusPx()
        val halfKey = keySizePx() / 2.0
        if (dist < orbit - halfKey * DialpadFit.TOUCH_HIT_FACTOR || dist > orbit + halfKey * DialpadFit.TOUCH_HIT_FACTOR) return null
        val digit = RotaryDialGeometry.digitForAngle(pointerAngleDeg(x, y)) ?: return null
        val (hx, hy) = RotaryDialGeometry.position(centerX(), centerY(), orbit, digit)
        val hit = hypot(x - hx, y - hy)
        return if (hit <= halfKey * DialpadFit.TOUCH_HIT_FACTOR) digit else null
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (returnAnimator?.isRunning == true) return false
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) return false
        val digit = digitAt(ev.x, ev.y) ?: return false
        dragDigit = digit
        dragRotationDeg = 0.0
        lastPointerAngleDeg = pointerAngleDeg(ev.x, ev.y)
        lastTickBucket = DialSoundLogic.clickBucket(0.0)
        // Claim the gesture before the digit button sees it, so the page
        // does not scroll and a plain tap cannot enter a digit by touch.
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
                if (kotlin.math.abs(delta) > 60.0) return true
                dragRotationDeg = RotaryDialGeometry.clampedRotationDeg(
                    digit, dragRotationDeg + delta
                )
                rotor.rotation = dragRotationDeg.toFloat()
                // Ratchet sound: one click per crossed 15-degree step, with
                // the finger, so longer pulls (9, 0) produce more clicks.
                // The player throttles bursts; clicks never block touch.
                val bucket = DialSoundLogic.clickBucket(dragRotationDeg)
                if (bucket != lastTickBucket) {
                    val crossed = abs(bucket - lastTickBucket)
                    lastTickBucket = bucket
                    repeat(minOf(crossed, 3)) { soundPlayer.playClick() }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val enter = RotaryDialGeometry.shouldEnterOnRelease(digit, dragRotationDeg)
                finishDrag(returnDigit = if (enter) digit else null)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                finishDrag(returnDigit = null)
                return true
            }
        }
        return true
    }

    private fun finishDrag(returnDigit: Char?) {
        val digit = returnDigit
        val from = dragRotationDeg
        dragDigit = null
        dragRotationDeg = 0.0
        returnAnimator?.cancel()
        if (from <= 0.5) {
            rotor.rotation = 0f
            if (digit != null) {
                soundPlayer.playKeyTone(digit)
                onDigit(digit.toString())
            }
            return
        }
        var lastReturnBucket = DialSoundLogic.clickBucket(from)
        val animator = ValueAnimator.ofFloat(from.toFloat(), 0f).apply {
            duration = RotaryDialGeometry.returnDurationMs(from)
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val current = anim.animatedValue as Float
                rotor.rotation = current
                // Return ratchet: clicks keep pace with the springing
                // wheel until it is back at rest, then (below) the digit
                // tone marks acceptance. A cancelled drag hears these
                // same clicks but never the digit tone.
                val bucket = DialSoundLogic.clickBucket(current.toDouble())
                if (bucket != lastReturnBucket) {
                    lastReturnBucket = bucket
                    soundPlayer.playClick()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    rotor.rotation = 0f
                    returnAnimator = null
                    if (digit != null) {
                        soundPlayer.playKeyTone(digit)
                        onDigit(digit.toString())
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    rotor.rotation = 0f
                    returnAnimator = null
                }
            })
        }
        returnAnimator = animator
        animator.start()
    }

    override fun onDetachedFromWindow() {
        // The shared DialSoundPlayer is owned by MainActivity and released
        // there on destroy; detaching this view only stops the animation.
        returnAnimator?.cancel()
        returnAnimator = null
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
        val pad = UiKit.dp(context, 6).toDouble()
        val radius = (minOf(w, h) / 2.0 - pad).coerceAtLeast(0.0)
        val orbit = radius * 0.74
        val keySize = keySizePx()
        val density = resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        for ((digit, key) in digitViews) {
            val (x, y) = RotaryDialGeometry.position(cx, cy, orbit, digit)
            // Digit glyph scales with the hole so numbers never overflow
            // small discs (previously a fixed 23sp clipped/overlapped).
            key.textSize = ((keySize.toFloat() / density) * 0.44f).coerceIn(9f, 30f)
            val half = keySize / 2
            key.layout(
                (x - half).toInt(), (y - half).toInt(),
                (x + half).toInt(), (y + half).toInt()
            )
        }
    }
}
