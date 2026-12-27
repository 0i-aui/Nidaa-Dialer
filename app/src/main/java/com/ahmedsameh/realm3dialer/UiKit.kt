package com.ahmedsameh.realm3dialer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.widget.ImageView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Shared visual tokens, bundled Google Fonts (Cairo + Plus Jakarta Sans),
 * drawable helpers, and async thumbnail loading with an in-memory LRU cache.
 */
object UiKit {

    private var arabicFont: Typeface? = null
    private var arabicBoldFont: Typeface? = null
    private var numericFont: Typeface? = null
    private var numericBoldFont: Typeface? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    val ioExecutor: ExecutorService = Executors.newFixedThreadPool(2)

    private val photoCache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024L).toInt() / 16).coerceIn(2048, 8192)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val avatarPalette = listOf(
        R.color.avatar_1_start to R.color.avatar_1_end,
        R.color.avatar_2_start to R.color.avatar_2_end,
        R.color.avatar_3_start to R.color.avatar_3_end,
        R.color.avatar_4_start to R.color.avatar_4_end,
        R.color.avatar_5_start to R.color.avatar_5_end,
        R.color.avatar_6_start to R.color.avatar_6_end
    )

    fun arabic(context: Context, bold: Boolean = false): Typeface {
        val base = arabicFont ?: runCatching {
            context.resources.getFont(R.font.cairo)
        }.getOrElse { Typeface.DEFAULT }.also { arabicFont = it }
        if (!bold) return base
        return arabicBoldFont ?: Typeface.create(base, Typeface.BOLD).also { arabicBoldFont = it }
    }

    fun numeric(context: Context, bold: Boolean = false): Typeface {
        val base = numericFont ?: runCatching {
            context.resources.getFont(R.font.plus_jakarta_sans)
        }.getOrElse { Typeface.SANS_SERIF }.also { numericFont = it }
        if (!bold) return base
        return numericBoldFont ?: Typeface.create(base, Typeface.BOLD).also { numericBoldFont = it }
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun rounded(
        context: Context,
        fill: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(context, radiusDp)
        setColor(fill)
        if (strokeColor != null) {
            setStroke(dpF(context, strokeWidthDp).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun oval(
        context: Context,
        fill: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (strokeColor != null) {
            setStroke(dpF(context, strokeWidthDp).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun rippleRect(
        context: Context,
        fill: Int,
        radiusDp: Float,
        ripple: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(ripple),
        rounded(context, fill, radiusDp, strokeColor, strokeWidthDp),
        rounded(context, 0xFFFFFFFF.toInt(), radiusDp)
    )

    fun rippleOval(
        context: Context,
        fill: Int,
        ripple: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Float = 1f
    ): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(ripple),
        oval(context, fill, strokeColor, strokeWidthDp),
        oval(context, 0xFFFFFFFF.toInt())
    )

    fun gradientRect(
        context: Context,
        start: Int,
        end: Int,
        radiusDp: Float,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(start, end)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(context, radiusDp)
    }

    fun gradientRippleRect(
        context: Context,
        start: Int,
        end: Int,
        radiusDp: Float,
        ripple: Int
    ): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(ripple),
        gradientRect(context, start, end, radiusDp),
        rounded(context, 0xFFFFFFFF.toInt(), radiusDp)
    )

    fun avatarGradient(context: Context, seed: String): GradientDrawable {
        val idx = if (seed.isEmpty()) 0 else abs(seed.hashCode()) % avatarPalette.size
        val (s, e) = avatarPalette[idx]
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(context.getColor(s), context.getColor(e))
        ).apply {
            shape = GradientDrawable.OVAL
        }
    }

    fun tintedIcon(context: Context, resId: Int, color: Int, sizeDp: Int = 22): Drawable? {
        val d = context.getDrawable(resId)?.mutate() ?: return null
        d.setTint(color)
        val px = dp(context, sizeDp)
        d.setBounds(0, 0, px, px)
        return d
    }

    fun tapHaptic(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /**
     * Async contact thumbnail loader backed by an in-memory LruCache.
     * Clears any previous bitmap immediately when recycled and checks
     * [tag] before binding on the UI thread to prevent image flashing.
     */
    fun loadPhoto(
        context: Context,
        uri: Uri?,
        imageView: ImageView,
        fallbackView: View,
        onLoaded: ((Boolean) -> Unit)? = null
    ) {
        if (uri == null) {
            imageView.tag = null
            imageView.setImageDrawable(null)
            imageView.visibility = View.GONE
            fallbackView.visibility = View.VISIBLE
            onLoaded?.invoke(false)
            return
        }
        val key = uri.toString()
        imageView.tag = key
        val cached = photoCache.get(key)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            imageView.visibility = View.VISIBLE
            fallbackView.visibility = View.GONE
            onLoaded?.invoke(true)
            return
        }
        imageView.setImageDrawable(null)
        imageView.visibility = View.GONE
        fallbackView.visibility = View.VISIBLE
        val appCtx = context.applicationContext
        ioExecutor.execute {
            val bitmap = runCatching {
                appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
            if (bitmap != null) {
                photoCache.put(key, bitmap)
            }
            mainHandler.post {
                if (imageView.tag != key) return@post
                if (bitmap != null) {
                    imageView.setImageBitmap(bitmap)
                    imageView.visibility = View.VISIBLE
                    fallbackView.visibility = View.GONE
                    onLoaded?.invoke(true)
                } else {
                    imageView.setImageDrawable(null)
                    imageView.visibility = View.GONE
                    fallbackView.visibility = View.VISIBLE
                    onLoaded?.invoke(false)
                }
            }
        }
    }

    /** Enables edge-to-edge layout on API 29+. */
    fun enableEdgeToEdge(window: Window) {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Reads system bar insets safely on API 29+. */
    fun applySystemBarPadding(
        target: View,
        applyTop: Boolean = true,
        applyBottom: Boolean = true,
        extraTopDp: Int = 0,
        extraBottomDp: Int = 0
    ) {
        val baseLeft = target.paddingLeft
        val baseTop = target.paddingTop
        val baseRight = target.paddingRight
        val baseBottom = target.paddingBottom
        val extraTop = dp(target.context, extraTopDp)
        val extraBottom = dp(target.context, extraBottomDp)
        target.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            val top = if (applyTop) insets.systemWindowInsetTop else 0
            @Suppress("DEPRECATION")
            val bottom = if (applyBottom) insets.systemWindowInsetBottom else 0
            v.setPadding(
                baseLeft,
                if (applyTop) baseTop + top + extraTop else baseTop,
                baseRight,
                if (applyBottom) baseBottom + bottom + extraBottom else baseBottom
            )
            insets
        }
        target.requestApplyInsets()
    }

    /** Returns the initial glyph to show inside an avatar circle. */
    fun avatarInitial(name: String?): String {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return "؟"
        val first = trimmed[0]
        return if (first.isDigit() || first == '+' || first == '*' || first == '#') "؟"
        else first.uppercaseChar().toString()
    }

    private val timeOnlyFormat = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() =
            java.text.SimpleDateFormat("h:mm a", java.util.Locale("ar"))
    }
    private val shortDateFormat = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() =
            java.text.SimpleDateFormat("d MMM، h:mm a", java.util.Locale("ar"))
    }

    /** Readable Egyptian/Arabic relative date formatting for recents and recordings. */
    fun relativeTimeLabel(timeMillis: Long): String {
        val now = java.util.Calendar.getInstance()
        val then = java.util.Calendar.getInstance().apply { timeInMillis = timeMillis }
        val timeOnly = timeOnlyFormat.get()!!.format(java.util.Date(timeMillis))
        val sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
        val dayDiff = now.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR)
        return when {
            sameYear && dayDiff == 0 -> "اليوم، $timeOnly"
            sameYear && dayDiff == 1 -> "أمس، $timeOnly"
            else -> shortDateFormat.get()!!.format(java.util.Date(timeMillis))
        }
    }
}
