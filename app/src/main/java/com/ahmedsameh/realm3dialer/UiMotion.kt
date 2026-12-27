package com.ahmedsameh.realm3dialer

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Shared motion and touch feedback (respects system animator duration scale).
 */
object UiMotion {

    private const val PULSE_TAG = 0x55494D4F // "UIMO"

    fun animationsEnabled(context: Context): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) > 0f
    } catch (_: Exception) {
        true
    }

    /** Scale-down while pressed, spring back on release without consuming the touch. */
    fun pressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            if (animationsEnabled(v.context)) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate()
                        .scaleX(0.95f).scaleY(0.95f)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(170L)
                            .setInterpolator(OvershootInterpolator(2.1f))
                            .start()
                }
            }
            false
        }
    }

    /** Panel entrance: fade in while sliding gently from the tab's side. */
    fun enterPanel(panel: View, fromStart: Boolean) {
        if (!animationsEnabled(panel.context)) {
            panel.alpha = 1f
            panel.translationX = 0f
            return
        }
        panel.animate().cancel()
        val density = panel.resources.displayMetrics.density
        panel.alpha = 0f
        panel.translationX = (if (fromStart) 20f else -20f) * density
        panel.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(210L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    /** Small overshoot pop, e.g. the number display as digits land. */
    fun pop(view: View) {
        if (!animationsEnabled(view.context)) return
        view.animate().cancel()
        view.scaleX = 1.05f
        view.scaleY = 1.05f
        view.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(165L)
            .setInterpolator(OvershootInterpolator(2.4f))
            .start()
    }

    /** Fade a text change instead of swapping it abruptly. */
    fun fadeSwap(view: View, change: () -> Unit) {
        if (!animationsEnabled(view.context)) {
            change()
            return
        }
        view.animate().cancel()
        view.animate()
            .alpha(0.25f)
            .setDuration(100L)
            .withEndAction {
                change()
                view.animate().alpha(1f).setDuration(150L).start()
            }
            .start()
    }

    /** Gentle breathing scale + alpha pulse for ringing halo / recording indicator. */
    fun startPulse(view: View, maxScale: Float = 1.12f, minAlpha: Float = 0.28f, maxAlpha: Float = 0.72f) {
        if (!animationsEnabled(view.context)) return
        if (view.getTag(PULSE_TAG) is AnimatorSet) return
        val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.96f, maxScale).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
        }
        val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.96f, maxScale).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
        }
        val al = ObjectAnimator.ofFloat(view, View.ALPHA, maxAlpha, minAlpha).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
        }
        val set = AnimatorSet().apply {
            playTogether(sx, sy, al)
        }
        view.setTag(PULSE_TAG, set)
        set.start()
    }

    fun stopPulse(view: View, restoreAlpha: Float = 1f) {
        (view.getTag(PULSE_TAG) as? AnimatorSet)?.cancel()
        view.setTag(PULSE_TAG, null)
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = restoreAlpha
    }
}
