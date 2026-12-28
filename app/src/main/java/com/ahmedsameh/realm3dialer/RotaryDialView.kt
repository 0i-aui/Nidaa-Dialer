package com.ahmedsameh.realm3dialer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure geometry for the analog rotary dial. Angles follow screen coordinates:
 * 0 degrees is east (3 o'clock) and positive angles rotate clockwise, so
 * digit 1 sits just above east and the sequence runs counter-clockwise
 * (up, left, down) leaving a finger-stop gap in the south-east. Digit 0 is
 * at 75 degrees (bottom, slightly right), like a classic rotary phone.
 */
object RotaryDialGeometry {
    const val DIGITS = "1234567890"
    const val START_DEG = -15.0
    const val STEP_DEG = -30.0
    const val HIT_TOLERANCE_DEG = 18.0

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
}

/** Painted metal disc background: silver plate, teal center, handset and finger stop. */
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
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.5f)
        color = Color.argb(90, 40, 50, 60)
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

        // Finger-stop wedge in the south-east gap (between 0 and 1).
        canvas.save()
        canvas.rotate(38f, cx, cy)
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

        // Dark outlines where the digit holes sit (buttons are drawn on top).
        val orbit = radius * 0.74f
        val holeRadius = radius * 0.185f
        for (digit in RotaryDialGeometry.DIGITS) {
            val (x, y) = RotaryDialGeometry.position(
                cx.toDouble(), cy.toDouble(), orbit.toDouble(), digit
            )
            canvas.drawCircle(x.toFloat(), y.toFloat(), holeRadius, holePaint)
        }

        // Teal center with an original handset glyph.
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

/**
 * Rotary dial pad: a painted metal disc with real, focusable digit buttons
 * arranged around it. A simple tap on a digit always enters that digit
 * (no rotary drag gesture is required, so TalkBack and switch access work),
 * with a light press animation and haptic. Long-pressing 0 enters "+",
 * exactly like the classic keypad. All artwork is drawn in code; no
 * external assets are bundled.
 */
class RotaryDialPadView(
    context: Context,
    private val onDigit: (String) -> Unit
) : FrameLayout(context) {

    private val digitViews = LinkedHashMap<Char, TextView>()

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(
            RotaryDiscView(context),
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
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = "رقم $digit"
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    animate().scaleX(0.92f).scaleY(0.92f).setDuration(70L)
                        .withEndAction {
                            animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                        }
                        .start()
                    onDigit(digit.toString())
                }
                if (digit == '0') {
                    setOnLongClickListener {
                        UiKit.tapHaptic(it)
                        onDigit("+")
                        true
                    }
                }
            }
            digitViews[digit] = key
            addView(key, LayoutParams(0, 0))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = width
        val h = height
        if (w == 0 || h == 0) return
        val cx = w / 2.0
        val cy = h / 2.0
        val pad = UiKit.dp(context, 6).toDouble()
        val radius = (minOf(w, h) / 2.0 - pad).coerceAtLeast(0.0)
        val orbit = radius * 0.74
        val keySize = maxOf(UiKit.dp(context, 48), (radius * 0.37).toInt())
        for ((digit, key) in digitViews) {
            val (x, y) = RotaryDialGeometry.position(cx, cy, orbit, digit)
            val half = keySize / 2
            key.layout(
                (x - half).toInt(), (y - half).toInt(),
                (x + half).toInt(), (y + half).toInt()
            )
        }
    }
}
