package com.ahmedsameh.realm3dialer

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Upgraded swipe-to-answer / reject pill:
 * - Drag right to answer (emerald), left to reject (crimson)
 * - Smooth color interpolation + subtle border + centered handset icon
 * - Haptic tick when crossing the trigger threshold
 * - Accessible plain buttons remain alongside it for TalkBack/switch access
 */
class SwipeToAnswerView(context: Context) : View(context) {

    var onAnswer: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null
    var rightToAnswer: Boolean = true
        set(value) {
            field = value
            contentDescription = if (value) {
                "اسحب يمينًا للرد أو يسارًا للرفض"
            } else {
                "اسحب يسارًا للرد أو يمينًا للرفض"
            }
            invalidate()
        }

    private var dragX = 0f
    private var downX = 0f
    private var dragging = false
    private var crossedThreshold = false

    private val argb = ArgbEvaluator()
    private val greenColor = context.getColor(R.color.call_green)
    private val redColor = context.getColor(R.color.call_red)
    private val neutralTrack = context.getColor(R.color.surface_elevated)
    private val greenTrack = context.getColor(R.color.call_green_container)
    private val redTrack = context.getColor(R.color.call_red_container)
    private val strokeColor = context.getColor(R.color.stroke_subtle)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = neutralTrack }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.2f)
        color = strokeColor
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = greenColor }
    private val knobGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = UiKit.arabic(context, bold = true)
        textAlign = Paint.Align.CENTER
    }
    private val phoneIcon: Drawable? =
        context.getDrawable(R.drawable.ic_phone)?.mutate()?.apply {
            setTint(context.getColor(R.color.on_call_action))
        }
    private val endIcon: Drawable? =
        context.getDrawable(R.drawable.ic_call_end)?.mutate()?.apply {
            setTint(context.getColor(R.color.on_call_action))
        }

    init {
        contentDescription = "اسحب يمينًا للرد أو يسارًا للرفض"
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val radius = height / 2f
        val threshold = width * 0.32f
        val progress = (dragX / threshold).coerceIn(-1f, 1f)
        val absP = abs(progress)

        val answerProgress = if (rightToAnswer) progress else -progress
        // Track fill smoothly tints toward green/red as user drags
        trackPaint.color = when {
            answerProgress > 0f -> argb.evaluate(absP * 0.85f, neutralTrack, greenTrack) as Int
            answerProgress < 0f -> argb.evaluate(absP * 0.85f, neutralTrack, redTrack) as Int
            else -> neutralTrack
        }
        canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, radius, radius, trackPaint)
        canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, radius, radius, strokePaint)

        // Side hint labels fade softly away opposite to drag direction
        textPaint.textSize = height * 0.23f
        val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        val leftLabel = if (rightToAnswer) "رفض ❮" else "رد ❮"
        val rightLabel = if (rightToAnswer) "❯ رد" else "❯ رفض"
        textPaint.color = if (rightToAnswer) redColor else greenColor
        textPaint.alpha = ((1f - progress.coerceAtLeast(0f)) * 210).toInt().coerceIn(40, 230)
        canvas.drawText(leftLabel, width * 0.18f, baseline, textPaint)
        textPaint.color = if (rightToAnswer) greenColor else redColor
        textPaint.alpha = ((1f + progress.coerceAtMost(0f)) * 210).toInt().coerceIn(40, 230)
        canvas.drawText(rightLabel, width * 0.82f, baseline, textPaint)

        val knobRadius = radius - UiKit.dpF(context, 7f)
        val centerX = (width / 2f + dragX)
            .coerceIn(knobRadius + UiKit.dpF(context, 7f), width - knobRadius - UiKit.dpF(context, 7f))
        val knobColor = when {
            answerProgress < 0f -> argb.evaluate(absP.coerceIn(0f, 1f), greenColor, redColor) as Int
            else -> greenColor
        }

        // Subtle outer halo ring
        knobGlowPaint.color = knobColor
        knobGlowPaint.alpha = if (dragging) 58 else 36
        canvas.drawCircle(centerX, height / 2f, knobRadius + UiKit.dpF(context, if (dragging) 6f else 3f), knobGlowPaint)

        knobPaint.color = knobColor
        canvas.drawCircle(centerX, height / 2f, knobRadius, knobPaint)

        // Draw phone / hangup vector inside the knob
        val icon = if (answerProgress < -0.25f) endIcon else phoneIcon
        val half = (knobRadius * 0.48f).toInt()
        icon?.let {
            it.setBounds(
                centerX.toInt() - half,
                (height / 2f).toInt() - half,
                centerX.toInt() + half,
                (height / 2f).toInt() + half
            )
            it.draw(canvas)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0) return false
        val threshold = width * 0.32f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                dragging = true
                crossedThreshold = false
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    dragX = event.x - downX
                    val nowCrossed = abs(dragX) > threshold
                    if (nowCrossed && !crossedThreshold) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    crossedThreshold = nowCrossed
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val effective = if (rightToAnswer) dragX else -dragX
                    when {
                        effective > threshold -> onAnswer?.invoke()
                        effective < -threshold -> onReject?.invoke()
                    }
                    performClick()
                }
                dragX = 0f
                dragging = false
                crossedThreshold = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
