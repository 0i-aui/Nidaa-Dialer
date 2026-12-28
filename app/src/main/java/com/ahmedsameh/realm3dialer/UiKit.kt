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
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Shared visual tokens, bundled Google Fonts (Cairo + Plus Jakarta Sans),
 * drawable helpers, and async downsampled thumbnail loading with LRU cache.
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
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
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

    @Volatile
    private var cachedThemePreset: Int = DialPrefs.THEME_SAPPHIRE

    fun syncTheme(context: Context) {
        cachedThemePreset = DialPrefs(context).accentTheme
    }

    fun themedColor(context: Context, resId: Int): Int =
        resolveColor(context, resId, cachedThemePreset)

    private fun isNightMode(context: Context): Boolean =
        (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun resolveColor(context: Context, resId: Int, themePreset: Int): Int {
        if (themePreset == DialPrefs.THEME_SAPPHIRE) return context.getColor(resId)
        val night = isNightMode(context)
        val accent = when (themePreset) {
            DialPrefs.THEME_EMERALD -> if (night) 0xFF059669.toInt() else 0xFF047857.toInt()
            DialPrefs.THEME_INDIGO -> if (night) 0xFF4F46E5.toInt() else 0xFF4338CA.toInt()
            DialPrefs.THEME_AMBER -> if (night) 0xFFD97706.toInt() else 0xFFB45309.toInt()
            else -> return context.getColor(resId)
        }
        return when (resId) {
            R.color.accent,
            R.color.incall_tile_active -> accent
            R.color.accent_container -> (accent and 0x00FFFFFF) or (if (night) 0x3A000000 else 0x1E000000)
            R.color.accent_ripple -> (accent and 0x00FFFFFF) or 0x33000000
            else -> context.getColor(resId)
        }
    }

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
        val colors = avatarGradientColors(context, seed)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            shape = GradientDrawable.OVAL
        }
    }

    /** Updates an existing oval GradientDrawable in place to avoid allocations during scrolling. */
    fun applyAvatarGradient(view: View, seed: String) {
        val colors = avatarGradientColors(view.context, seed)
        val existing = view.background as? GradientDrawable
        if (existing != null) {
            existing.colors = colors
        } else {
            view.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                shape = GradientDrawable.OVAL
            }
        }
    }

    private fun avatarGradientColors(context: Context, seed: String): IntArray {
        val idx = if (seed.isEmpty()) 0 else abs(seed.hashCode()) % avatarPalette.size
        val (s, e) = avatarPalette[idx]
        return intArrayOf(context.getColor(s), context.getColor(e))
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
     * Async contact thumbnail loader with power-of-2 downsampling (max 256px)
     * and an in-memory LRU cache to prevent OOM and frame drops on Realme 3.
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
            val bitmap = decodeSampledBitmap(appCtx, uri, maxDimPx = 256)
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

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDimPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@runCatching context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimPx * 2 ||
                bounds.outHeight / sampleSize > maxDimPx * 2
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull()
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

    /** Reads system bar and cutout insets safely on API 29+. */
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
            val topInset = maxOf(
                if (applyTop) insets.systemWindowInsetTop else 0,
                if (applyTop) insets.displayCutout?.safeInsetTop ?: 0 else 0
            )
            @Suppress("DEPRECATION")
            val bottomInset = if (applyBottom) insets.systemWindowInsetBottom else 0
            v.setPadding(
                baseLeft,
                if (applyTop) baseTop + topInset + extraTop else baseTop,
                baseRight,
                if (applyBottom) baseBottom + bottomInset + extraBottom else baseBottom
            )
            insets
        }
        target.requestApplyInsets()
    }

    /** Adds navigation-bar inset to a view's bottomMargin (e.g., floating snackbar). */
    fun applyBottomMarginInset(target: View, baseBottomDp: Int) {
        val basePx = dp(target.context, baseBottomDp)
        target.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            val bottomInset = insets.systemWindowInsetBottom
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.bottomMargin = basePx + bottomInset
                v.layoutParams = lp
            }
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
            java.text.SimpleDateFormat("h:mm a", Locale("ar"))
    }
    private val shortDateFormat = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() =
            java.text.SimpleDateFormat("d MMM، h:mm a", Locale("ar"))
    }

    /** Readable Arabic relative date formatting that handles year boundaries accurately. */
    fun relativeTimeLabel(timeMillis: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = timeMillis }
        val timeOnly = timeOnlyFormat.get()!!.format(Date(timeMillis))
        val isToday = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        if (isToday) return "اليوم، $timeOnly"
        val yesterdayCheck = (then.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val isYesterday = now.get(Calendar.YEAR) == yesterdayCheck.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == yesterdayCheck.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) return "أمس، $timeOnly"
        return shortDateFormat.get()!!.format(Date(timeMillis))
    }
}
