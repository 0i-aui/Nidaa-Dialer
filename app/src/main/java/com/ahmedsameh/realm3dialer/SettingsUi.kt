package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.io.File

/**
 * Reusable, clean Material-3-inspired Settings components (RTL Arabic) and
 * safe external URL / path-confinement helpers shared by [MainActivity].
 */
object SettingsUi {

    const val GITHUB_REPO_URL = "https://github.com/0i-aui/Realme3-Dialer"
    const val GITHUB_RELEASES_URL = "https://github.com/0i-aui/Realme3-Dialer/releases"
    const val GITHUB_V140_RELEASE_URL = "https://github.com/0i-aui/Realme3-Dialer/releases/tag/v1.4.0"
    const val GITHUB_DISPLAY = "github.com/0i-aui/Realme3-Dialer"

    /** Pure URL validator: permits only well-formed https URLs with a non-empty host. */
    internal fun isSafeExternalUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val rest = trimmed.substring(8)
        if (rest.isEmpty() || rest.any { it.isWhitespace() } || rest.contains('\\')) return false
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || authority.contains('@')) return false
        val host = authority.substringBefore(':')
        return host.isNotBlank() &&
            host.contains('.') &&
            host.split('.').all { label -> label.isNotEmpty() }
    }

    /** Pure path-confinement check: verifies [candidate] stays directly inside [parentDir]. */
    internal fun isConfinedChildFile(parentDir: File, candidate: File): Boolean {
        return try {
            val baseCanonical = parentDir.canonicalPath
            val targetCanonical = candidate.canonicalPath
            val prefix = if (baseCanonical.endsWith(File.separator)) baseCanonical else baseCanonical + File.separator
            targetCanonical.startsWith(prefix) && candidate.parentFile?.canonicalPath == baseCanonical
        } catch (_: Exception) {
            false
        }
    }

    fun openSafeExternalUrl(
        activity: Activity,
        rawUrl: String,
        onError: (String) -> Unit
    ) {
        if (!isSafeExternalUrl(rawUrl)) {
            onError("تم منع فتح رابط غير آمن.")
            return
        }
        val uri = Uri.parse(rawUrl.trim())
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        runCatching { activity.startActivity(intent) }
            .onFailure { onError("لا يوجد متصفح متاح لفتح الرابط.") }
    }

    fun copyText(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun categoryLabel(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12.5f
        typeface = UiKit.arabic(context, bold = true)
        setTextColor(UiKit.themedColor(context, R.color.accent))
        gravity = Gravity.START
        setPadding(UiKit.dp(context, 6), UiKit.dp(context, 14), UiKit.dp(context, 6), UiKit.dp(context, 6))
    }

    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        background = UiKit.rounded(
            context,
            UiKit.themedColor(context, R.color.surface_elevated),
            22f,
            UiKit.themedColor(context, R.color.stroke_subtle),
            1f
        )
        elevation = UiKit.dp(context, 1).toFloat()
        val p = UiKit.dp(context, 4)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = UiKit.dp(context, 4)
        }
    }

    fun divider(context: Context): View = View(context).apply {
        setBackgroundColor(UiKit.themedColor(context, R.color.stroke_subtle))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            UiKit.dp(context, 1).coerceAtLeast(1)
        ).apply {
            marginStart = UiKit.dp(context, 58)
            marginEnd = UiKit.dp(context, 12)
        }
    }

    fun iconBadge(
        context: Context,
        iconRes: Int,
        tintColor: Int,
        bgColor: Int,
        sizeDp: Int = 36
    ): FrameIcon {
        return FrameIcon(context, iconRes, tintColor, bgColor, sizeDp)
    }

    fun chip(context: Context, label: String, fgColor: Int, bgColor: Int): TextView = TextView(context).apply {
        text = label
        textSize = 11.5f
        typeface = UiKit.arabic(context, bold = true)
        setTextColor(fgColor)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiKit.dp(context, 99).toFloat()
            setColor(bgColor)
        }
        val h = UiKit.dp(context, 10)
        val v = UiKit.dp(context, 4)
        setPadding(h, v, h, v)
    }

    /** Clean settings toggle row with icon badge, title, optional subtitle, and Switch. */
    fun toggleRow(
        context: Context,
        iconRes: Int,
        iconTintRes: Int,
        iconBgRes: Int,
        title: String,
        subtitle: String?,
        checked: Boolean,
        onToggle: (Switch, Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = UiKit.dp(context, 60)
            val hp = UiKit.dp(context, 12)
            val vp = UiKit.dp(context, 10)
            setPadding(hp, vp, hp, vp)
            background = UiKit.rippleRect(
                context,
                Color.TRANSPARENT,
                18f,
                UiKit.themedColor(context, R.color.neutral_ripple)
            )
            isClickable = true
            isFocusable = true
        }
        val badge = iconBadge(
            context,
            iconRes,
            UiKit.themedColor(context, iconTintRes),
            UiKit.themedColor(context, iconBgRes),
            36
        )
        row.addView(badge, LinearLayout.LayoutParams(UiKit.dp(context, 36), UiKit.dp(context, 36)))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(UiKit.dp(context, 12), 0, UiKit.dp(context, 10), 0)
        }
        val titleView = TextView(context).apply {
            text = title
            textSize = 14.5f
            typeface = UiKit.arabic(context, bold = true)
            setTextColor(UiKit.themedColor(context, R.color.on_surface))
        }
        textCol.addView(titleView)
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(TextView(context).apply {
                text = subtitle
                textSize = 12f
                typeface = UiKit.arabic(context, bold = false)
                setTextColor(UiKit.themedColor(context, R.color.on_surface_variant))
                setPadding(0, UiKit.dp(context, 2), 0, 0)
            })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val sw = Switch(context).apply {
            isChecked = checked
            contentDescription = title
            minimumWidth = UiKit.dp(context, 48)
            minimumHeight = UiKit.dp(context, 48)
            setOnCheckedChangeListener { _, isChecked -> onToggle(this, isChecked) }
        }
        row.addView(sw)
        row.setOnClickListener {
            UiKit.tapHaptic(it)
            sw.toggle()
        }
        return row to sw
    }

    /** Clean settings action row with icon badge, title, dynamic subtitle, optional trailing action icon. */
    data class ActionRowViews(
        val root: LinearLayout,
        val title: TextView,
        val subtitle: TextView,
        val trailingIcon: ImageView
    )

    fun actionRow(
        context: Context,
        iconRes: Int,
        iconTintRes: Int,
        iconBgRes: Int,
        title: String,
        subtitle: String?,
        trailingActionIconRes: Int? = null,
        trailingActionDesc: String? = null,
        onTrailingClick: (() -> Unit)? = null,
        onClick: () -> Unit
    ): ActionRowViews {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = UiKit.dp(context, 60)
            val hp = UiKit.dp(context, 12)
            val vp = UiKit.dp(context, 10)
            setPadding(hp, vp, hp, vp)
            background = UiKit.rippleRect(
                context,
                Color.TRANSPARENT,
                18f,
                UiKit.themedColor(context, R.color.neutral_ripple)
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                UiKit.tapHaptic(it)
                onClick()
            }
        }
        val badge = iconBadge(
            context,
            iconRes,
            UiKit.themedColor(context, iconTintRes),
            UiKit.themedColor(context, iconBgRes),
            36
        )
        row.addView(badge, LinearLayout.LayoutParams(UiKit.dp(context, 36), UiKit.dp(context, 36)))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(UiKit.dp(context, 12), 0, UiKit.dp(context, 8), 0)
        }
        val titleView = TextView(context).apply {
            text = title
            textSize = 14.5f
            typeface = UiKit.arabic(context, bold = true)
            setTextColor(UiKit.themedColor(context, R.color.on_surface))
        }
        val subtitleView = TextView(context).apply {
            text = subtitle.orEmpty()
            textSize = 12f
            typeface = UiKit.arabic(context, bold = false)
            setTextColor(UiKit.themedColor(context, R.color.on_surface_variant))
            visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
            setPadding(0, UiKit.dp(context, 2), 0, 0)
        }
        textCol.addView(titleView)
        textCol.addView(subtitleView)
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (trailingActionIconRes != null && onTrailingClick != null) {
            val extraBtn = ImageButton(context).apply {
                setImageResource(trailingActionIconRes)
                imageTintList = ColorStateList.valueOf(UiKit.themedColor(context, R.color.on_surface_variant))
                contentDescription = trailingActionDesc ?: title
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                background = UiKit.rippleRect(
                    context,
                    UiKit.themedColor(context, R.color.surface_variant),
                    99f,
                    UiKit.themedColor(context, R.color.neutral_ripple)
                )
                setPadding(UiKit.dp(context, 12), UiKit.dp(context, 12), UiKit.dp(context, 12), UiKit.dp(context, 12))
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    onTrailingClick()
                }
            }
            row.addView(extraBtn, LinearLayout.LayoutParams(UiKit.dp(context, 48), UiKit.dp(context, 48)).apply {
                marginEnd = UiKit.dp(context, 4)
            })
        }

        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.ic_back_rtl)
            imageTintList = ColorStateList.valueOf(UiKit.themedColor(context, R.color.on_surface_variant))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0.65f
            scaleX = -1f // points left in RTL to indicate forward drill-in
        }
        row.addView(chevron, LinearLayout.LayoutParams(UiKit.dp(context, 18), UiKit.dp(context, 18)))

        return ActionRowViews(row, titleView, subtitleView, chevron)
    }

    /** Small rounded icon badge without pulling in extra layout nesting. */
    class FrameIcon(
        context: Context,
        iconRes: Int,
        tintColor: Int,
        bgColor: Int,
        sizeDp: Int
    ) : android.widget.FrameLayout(context) {
        init {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiKit.dp(context, (sizeDp * 0.32f).toInt()).toFloat()
                setColor(bgColor)
            }
            val icon = ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(tintColor)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val iconSize = UiKit.dp(context, (sizeDp * 0.54f).toInt())
            addView(icon, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        }
    }
}
