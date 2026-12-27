package com.ahmedsameh.realm3dialer

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * Refined swipe-to-answer / reject pill:
 * - Drag right to answer (emerald), left to reject (crimson)
 * - Idle animated outward chevron cues + breathing center knob halo
 * - Subtle edge icons (hang-up left, handset right) + clear Arabic labels
 * - Smooth track & knob color morph + haptic tick at trigger threshold
 * - Spring-back overshoot animation on incomplete swipe
 */
class SwipeToAnswerView(context: Context) : View(context) {

    var onAnswer: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null

    private var dragX = 0f
    private var downX = 0f
    private var dragging = false
    private var crossedThreshold = false
    private var idlePhase = 0f

    private var springAnimator: ValueAnimator? = null
    private var idleAnimator: ValueAnimator? = null

    private val argb = ArgbEvaluator()
    private val greenColor = context.getColor(R.color.call_green)
    private val greenDarkColor = context.getColor(R.color.call_green_dark)
    private val redColor = context.getColor(R.color.call_red)
    private val neutralTrack = context.getColor(R.color.incall_dock_bg)
    private val greenTrack = context.getColor(R.color.call_green_container)
    private val redTrack = context.getColor(R.color.call_red_container)
    private val strokeColor = context.getColor(R.color.incall_dock_stroke)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = neutralTrack }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 1.2f)
        color = strokeColor
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = greenColor }
    private val knobRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2f)
        color = 0x55FFFFFF
    }
    private val knobGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val chevronPath = Path()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = UiKit.arabic(context, bold = true)
        textAlign = Paint.Align.CENTER
    }
    private val edgeBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val phoneIcon: Drawable? =
        context.getDrawable(R.drawable.ic_phone)?.mutate()?.apply {
            setTint(context.getColor(R.color.on_call_action))
        }
    private val endIcon: Drawable? =
        context.getDrawable(R.drawable.ic_call_end)?.mutate()?.apply {
            setTint(context.getColor(R.color.on_call_action))
        }
    private val edgePhoneIcon: Drawable? =
        context.getDrawable(R.drawable.ic_phone)?.mutate()?.apply {
            setTint(greenColor)
        }
    private val edgeEndIcon: Drawable? =
        context.getDrawable(R.drawable.ic_call_end)?.mutate()?.apply {
            setTint(redColor)
        }

    init {
        contentDescription = "اسحب يمينًا للرد أو يسارًا للرفض"
        isClickable = true
        elevation = UiKit.dpF(context, 3f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateIdleAnimation()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateIdleAnimation()
    }

    override fun onDetachedFromWindow() {
        stopIdleAnimation()
        springAnimator?.cancel()
        springAnimator = null
        super.onDetachedFromWindow()
    }

    private fun updateIdleAnimation() {
        val shouldRun = isAttachedToWindow &&
            visibility == VISIBLE &&
            !dragging &&
            UiMotion.animationsEnabled(context)
        if (!shouldRun) {
            stopIdleAnimation()
            return
        }
        if (idleAnimator?.isRunning == true) return
        idleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                idlePhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopIdleAnimation() {
        idleAnimator?.cancel()
        idleAnimator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cy = height / 2f
        val radius = cy
        val threshold = width * 0.31f
        val progress = (dragX / threshold).coerceIn(-1f, 1f)
        val absP = abs(progress)

        // Track fill smoothly tints toward green/red as user drags
        trackPaint.color = when {
            progress > 0f -> argb.evaluate(absP * 0.90f, neutralTrack, greenTrack) as Int
            progress < 0f -> argb.evaluate(absP * 0.90f, neutralTrack, redTrack) as Int
            else -> neutralTrack
        }
        val strokeInset = UiKit.dpF(context, 1f)
        canvas.drawRoundRect(
            strokeInset,
            strokeInset,
            width - strokeInset,
            height - strokeInset,
            radius,
            radius,
            trackPaint
        )
        strokePaint.color = when {
            progress > 0.08f -> argb.evaluate(absP, strokeColor, greenColor) as Int
            progress < -0.08f -> argb.evaluate(absP, strokeColor, redColor) as Int
            else -> strokeColor
        }
        canvas.drawRoundRect(
            strokeInset,
            strokeInset,
            width - strokeInset,
            height - strokeInset,
            radius,
            radius,
            strokePaint
        )

        val inset = UiKit.dpF(context, 7f)
        val knobRadius = radius - inset
        val centerX = (width / 2f + dragX)
            .coerceIn(knobRadius + inset, width - knobRadius - inset)

        // Soft tinted edge circles + small icons for clear left/right affordance
        val edgePad = UiKit.dpF(context, 24f)
        val edgeBadgeR = UiKit.dpF(context, 16f)
        val edgeIconHalf = UiKit.dp(context, 9)

        val leftAlpha = ((1f - progress.coerceAtLeast(0f)) * 255).toInt().coerceIn(50, 255)
        edgeBadgePaint.color = redTrack
        edgeBadgePaint.alpha = (leftAlpha * 0.85f).toInt()
        canvas.drawCircle(edgePad, cy, edgeBadgeR, edgeBadgePaint)
        edgeEndIcon?.let {
            it.alpha = leftAlpha
            it.setBounds(
                edgePad.toInt() - edgeIconHalf,
                cy.toInt() - edgeIconHalf,
                edgePad.toInt() + edgeIconHalf,
                cy.toInt() + edgeIconHalf
            )
            it.draw(canvas)
        }

        val rightAlpha = ((1f + progress.coerceAtMost(0f)) * 255).toInt().coerceIn(50, 255)
        edgeBadgePaint.color = greenTrack
        edgeBadgePaint.alpha = (rightAlpha * 0.85f).toInt()
        canvas.drawCircle(width - edgePad, cy, edgeBadgeR, edgeBadgePaint)
        edgePhoneIcon?.let {
            it.alpha = rightAlpha
            it.setBounds(
                (width - edgePad).toInt() - edgeIconHalf,
                cy.toInt() - edgeIconHalf,
                (width - edgePad).toInt() + edgeIconHalf,
                cy.toInt() + edgeIconHalf
            )
            it.draw(canvas)
        }

        // Arabic side labels next to edge badges
        textPaint.textSize = UiKit.dpF(context, 13.5f)
        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        textPaint.color = redColor
        textPaint.alpha = ((1f - progress.coerceAtLeast(0f)) * 235).toInt().coerceIn(30, 235)
        canvas.drawText("رفض", width * 0.21f, baseline, textPaint)
        textPaint.color = greenColor
        textPaint.alpha = ((1f + progress.coerceAtMost(0f)) * 235).toInt().coerceIn(30, 235)
        canvas.drawText("رد", width * 0.79f, baseline, textPaint)

        // Animated outward chevron hints while idle
        if (!dragging && absP < 0.05f) {
            drawChevronPair(canvas, width / 2f, cy, knobRadius, isRight = true, color = greenColor)
            drawChevronPair(canvas, width / 2f, cy, knobRadius, isRight = false, color = redColor)
        }

        val knobColor = when {
            progress < 0f -> argb.evaluate(absP.coerceIn(0f, 1f), greenColor, redColor) as Int
            progress > 0f -> argb.evaluate(absP.coerceIn(0f, 1f), greenColor, greenDarkColor) as Int
            else -> greenColor
        }

        // Breathing idle halo ring around knob (expands on drag)
        val idleBreath = if (dragging) 0f else (0.5f + 0.5f * sin(idlePhase * Math.PI * 2.0)).toFloat()
        val glowExtra = UiKit.dpF(context, if (dragging) 8f else 3f + idleBreath * 6f)
        knobGlowPaint.color = knobColor
        knobGlowPaint.alpha = when {
            dragging -> 72
            else -> (30 + idleBreath * 38).toInt()
        }
        canvas.drawCircle(centerX, cy, knobRadius + glowExtra, knobGlowPaint)

        // Main circular knob
        knobPaint.color = knobColor
        canvas.drawCircle(centerX, cy, knobRadius, knobPaint)
        canvas.drawCircle(centerX, cy, knobRadius - UiKit.dpF(context, 1.5f), knobRingPaint)

        val icon = if (progress < -0.20f) endIcon else phoneIcon
        val half = (knobRadius * 0.45f).toInt()
        icon?.let {
            it.setBounds(
                centerX.toInt() - half,
                cy.toInt() - half,
                centerX.toInt() + half,
                cy.toInt() + half
            )
            it.draw(canvas)
        }
    }

    private fun drawChevronPair(
        canvas: Canvas,
        centerX: Float,
        cy: Float,
        knobRadius: Float,
        isRight: Boolean,
        color: Int
    ) {
        val dir = if (isRight) 1f else -1f
        val size = UiKit.dpF(context, 5.2f)
        val baseOffset = knobRadius + UiKit.dpF(context, 16f)
        val spacing = UiKit.dpF(context, 9f)
        chevronPaint.color = color
        for (i in 0..1) {
            val wave = ((idlePhase - i * 0.18f + 1f) % 1f)
            val alpha = (sin(wave * Math.PI) * 175).toInt().coerceIn(25, 190)
            chevronPaint.alpha = alpha
            val x = centerX + dir * (baseOffset + i * spacing)
            chevronPath.reset()
            chevronPath.moveTo(x - dir * size * 0.55f, cy - size)
            chevronPath.lineTo(x + dir * size * 0.45f, cy)
            chevronPath.lineTo(x - dir * size * 0.55f, cy + size)
            canvas.drawPath(chevronPath, chevronPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val threshold = width * 0.31f
        val maxDrag = (width / 2f - height / 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                springAnimator?.cancel()
                stopIdleAnimation()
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
                dragging = false
                crossedThreshold = false
                if (triggered) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    if (dragX > threshold) onAnswer?.invoke() else onReject?.invoke()
                    performClick()
                    dragX = 0f
                } else {
                    if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                    animateBackToCenter()
                }
                updateIdleAnimation()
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
            duration = 280L
            interpolator = OvershootInterpolator(1.9f)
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
