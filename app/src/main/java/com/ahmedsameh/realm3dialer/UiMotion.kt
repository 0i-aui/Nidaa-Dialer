package com.ahmedsameh.realm3dialer

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Shared motion and touch feedback (Ahmed, seq 487: the app felt
 * sterile and dead, with no animations at all). Framework Views only,
 * short and purposeful: press feedback on everything tappable, panel
 * transitions between tabs, a pop when a digit lands, and a gentle
 * avatar pulse while a call is ringing or dialing.
 *
 * Every animation checks the system animator duration scale first, so
 * a user who turned animations off in developer/accessibility settings
 * gets a still UI instead of motion they asked to remove.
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

    /** Rounded fill with a real ripple, so taps are visible. */
    fun rippleBackground(
        context: Context,
        fill: Int,
        radiusDp: Int,
        ripple: Int
    ): RippleDrawable {
        val density = context.resources.displayMetrics.density
        fun rounded(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(color)
        }
        return RippleDrawable(
            ColorStateList.valueOf(ripple),
            rounded(fill),
            rounded(0xFFFFFFFF.toInt())
        )
    }

    /** Two-stop diagonal gradient for avatars and the call button. */
    fun gradientBackground(
        context: Context,
        start: Int,
        end: Int,
        radiusDp: Int
    ): GradientDrawable {
        val density = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(start, end)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
        }
    }

    /**
     * Scale-down while pressed, spring back on release. The touch is
     * never consumed, so click and long-click handlers still fire and
     * the ripple still runs.
     */
    fun pressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            if (animationsEnabled(v.context)) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate()
                        .scaleX(0.95f).scaleY(0.95f)
                        .setDuration(90L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(160L)
                            .setInterpolator(OvershootInterpolator(2f))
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
        panel.translationX = (if (fromStart) 22f else -22f) * density
        panel.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(220L)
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
            .setDuration(180L)
            .setInterpolator(OvershootInterpolator(2.5f))
            .start()
    }

    /** Fade a text change instead of swapping it abruptly. */
    fun fadeSwap(view: View, change: () -> Unit) {
        if (!animationsEnabled(view.context)) {
            change()
            return
        }
        view.animate()
            .alpha(0.25f)
            .setDuration(110L)
            .withEndAction {
                change()
                view.animate().alpha(1f).setDuration(160L).start()
            }
            .start()
    }

    /**
     * Gentle breathing pulse for the in-call avatar while the call is
     * ringing/dialing. Idempotent: calling it again while pulsing is
     * a no-op, and [stopPulse] always restores scale 1.
     */
    fun startPulse(view: View) {
        if (!animationsEnabled(view.context)) return
        if (view.getTag(PULSE_TAG) is ObjectAnimator) return
        val animator = ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, 1.07f)
            .apply {
                duration = 850L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val scale = it.animatedValue as Float
                    view.scaleY = scale
                }
            }
        view.setTag(PULSE_TAG, animator)
        animator.start()
    }

    fun stopPulse(view: View) {
        (view.getTag(PULSE_TAG) as? ObjectAnimator)?.cancel()
        view.setTag(PULSE_TAG, null)
        view.scaleX = 1f
        view.scaleY = 1f
    }
}
