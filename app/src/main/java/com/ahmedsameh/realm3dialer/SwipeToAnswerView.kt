package com.ahmedsameh.realm3dialer

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.abs

/**
 * Upgraded swipe-to-answer / reject pill:
 * - Drag right to answer (emerald), left to reject (crimson)
 * - Smooth color interpolation + subtle border + centered handset icon
 * - Spring-back animation on cancel / incomplete swipe
 * - Haptic tick when crossing the trigger threshold
 * - Accessible plain buttons remain alongside it for TalkBack/switch access
 */
class SwipeToAnswerView(context: Context) : View(context) {

    var onAnswer: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null

    private var dragX = 0f
    private var downX = 0f
    private var dragging = false
    private var crossedThreshold = false
    private var springAnimator: ValueAnimator? = null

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

    override fun onDetachedFromWindow() {
        springAnimator?.cancel()
        springAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val radius = height / 2f
        val threshold = width * 0.32f
        val progress = (dragX / threshold).coerceIn(-1f, 1f)
        val absP = abs(progress)

        // Track fill smoothly tints toward green/red as user drags
        trackPaint.color = when {
            progress > 0f -> argb.evaluate(absP * 0.85f, neutralTrack, greenTrack) as Int
            progress < 0f -> argb.evaluate(absP * 0.85f, neutralTrack, redTrack) as Int
            else -> neutralTrack
        }
        canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, radius, radius, trackPaint)
        canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, radius, radius, strokePaint)

        // Side hint labels fade softly away opposite to drag direction
        textPaint.textSize = height * 0.22f
        val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        textPaint.color = redColor
        textPaint.alpha = ((1f - progress.coerceAtLeast(0f)) * 220).toInt().coerceIn(35, 235)
        canvas.drawText("رفض ❮", width * 0.18f, baseline, textPaint)
        textPaint.color = greenColor
        textPaint.alpha = ((1f + progress.coerceAtMost(0f)) * 220).toInt().coerceIn(35, 235)
        canvas.drawText("❯ رد", width * 0.82f, baseline, textPaint)

        val inset = UiKit.dpF(context, 7f)
        val knobRadius = radius - inset
        val centerX = (width / 2f + dragX)
            .coerceIn(knobRadius + inset, width - knobRadius - inset)
        val knobColor = when {
            progress < 0f -> argb.evaluate(absP.coerceIn(0f, 1f), greenColor, redColor) as Int
            else -> greenColor
        }

        // Subtle outer halo ring expands on drag
        knobGlowPaint.color = knobColor
        knobGlowPaint.alpha = if (dragging || absP > 0.05f) 64 else 38
        canvas.drawCircle(
            centerX,
            height / 2f,
            knobRadius + UiKit.dpF(context, if (dragging) 6f else 3f),
            knobGlowPaint
        )

        knobPaint.color = knobColor
        canvas.drawCircle(centerX, height / 2f, knobRadius, knobPaint)

        val icon = if (progress < -0.22f) endIcon else phoneIcon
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
        val threshold = width * 0.32f
        val maxDrag = (width / 2f - height / 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                springAnimator?.cancel()
                downX = event.x
                dragging = true
                crossedThreshold = false
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    dragX = (event.x - downX).coerceIn(-maxDrag, maxDrag)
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
                val triggered = event.actionMasked == MotionEvent.ACTION_UP && abs(dragX) > threshold
                if (triggered) {
                    if (dragX > threshold) onAnswer?.invoke() else onReject?.invoke()
                    performClick()
                    dragX = 0f
                } else {
                    if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                    animateBackToCenter()
                }
                dragging = false
                crossedThreshold = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animateBackToCenter() {
        val start = dragX
        if (abs(start) < 1f || !UiMotion.animationsEnabled(context)) {
            dragX = 0f
            invalidate()
            return
        }
        springAnimator?.cancel()
        springAnimator = ValueAnimator.ofFloat(start, 0f).apply {
            duration = 260L
            interpolator = OvershootInterpolator(1.8f)
            addUpdateListener {
                dragX = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
