package com.ahmedsameh.realm3dialer

import android.content.Context
import android.net.Uri
import android.provider.CallLog
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

data class RecentRow(
    val name: String?,
    val number: String,
    val type: Int,
    val dateMillis: Long,
    val durationSeconds: Long,
    val simLabel: String?,
    val photoUri: Uri? = null,
    val isBlocked: Boolean = false,
    val repeatCount: Int = 1,
    val groupedCalls: List<RecentRow> = emptyList()
)

data class ContactRow(
    val name: String,
    val number: String,
    val photoUri: Uri?,
    val contactId: Long = -1L,
    val source: ContactSource = ContactSource.UNKNOWN,
    val accountName: String? = null,
    val typeLabel: String? = null,
    val isStarred: Boolean = false
)

/**
 * Sticky ListView adapter for call history. Uses [update] instead of
 * recreating the adapter so filtering preserves scroll position.
 */
class RecentAdapter(
    private val context: Context,
    private val onRowTap: (RecentRow, String) -> Unit,
    private val onQuickCall: (RecentRow, String) -> Unit,
    private val onRowLongPress: ((RecentRow, String) -> Unit)? = null
) : BaseAdapter() {

    private var rows: List<RecentRow> = emptyList()

    fun update(newRows: List<RecentRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): RecentRow = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    private class Holder(
        val cardView: LinearLayout,
        val avatarInitial: TextView,
        val avatarPhoto: ImageView,
        val title: TextView,
        val countBadge: TextView,
        val typeIcon: ImageView,
        val meta: TextView,
        val simBadge: TextView,
        val quickCall: ImageButton
    )

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = rows[position]
        val wrapper: View
        val holder: Holder
        if (convertView != null && convertView.tag is Holder) {
            wrapper = convertView
            holder = convertView.tag as Holder
        } else {
            val cardView = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
                background = UiKit.rippleRect(
                    context,
                    context.getColor(R.color.surface_elevated),
                    20f,
                    UiKit.themedColor(context, R.color.accent_ripple),
                    context.getColor(R.color.stroke_subtle),
                    1f
                )
                setPadding(
                    UiKit.dp(context, 14),
                    UiKit.dp(context, 12),
                    UiKit.dp(context, 10),
                    UiKit.dp(context, 12)
                )
                UiMotion.pressFeedback(this)
            }

            val avatarBox = FrameLayout(context)
            val avatarInitial = TextView(context).apply {
                textSize = 18f
                typeface = UiKit.arabic(context, bold = true)
                gravity = Gravity.CENTER
                setTextColor(context.getColor(R.color.on_call_action))
            }
            val avatarPhoto = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiKit.oval(context, context.getColor(R.color.surface_variant))
                clipToOutline = true
                visibility = View.GONE
            }
            val avSize = UiKit.dp(context, 48)
            avatarBox.addView(avatarInitial, FrameLayout.LayoutParams(avSize, avSize))
            avatarBox.addView(avatarPhoto, FrameLayout.LayoutParams(avSize, avSize))
            cardView.addView(avatarBox, LinearLayout.LayoutParams(avSize, avSize))

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(context).apply {
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            val countBadge = TextView(context).apply {
                textSize = 11f
                typeface = UiKit.numeric(context, bold = true)
                setPadding(
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1),
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1)
                )
                maxLines = 1
                visibility = View.GONE
            }
            titleRow.addView(
                title,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            titleRow.addView(
                countBadge,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = UiKit.dp(context, 6) }
            )
            val metaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
            }
            val typeIcon = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            metaRow.addView(
                typeIcon,
                LinearLayout.LayoutParams(UiKit.dp(context, 15), UiKit.dp(context, 15)).apply {
                    marginEnd = UiKit.dp(context, 5)
                }
            )
            val meta = TextView(context).apply {
                textSize = 12.5f
                typeface = UiKit.arabic(context, bold = false)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(context.getColor(R.color.on_surface_variant))
            }
            metaRow.addView(
                meta,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val simBadge = TextView(context).apply {
                textSize = 10.5f
                typeface = UiKit.arabic(context, bold = true)
                setTextColor(UiKit.themedColor(context, R.color.accent))
                background = UiKit.rounded(context, UiKit.themedColor(context, R.color.accent_container), 8f)
                setPadding(
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1),
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1)
                )
                maxLines = 1
                visibility = View.GONE
            }
            infoCol.addView(titleRow)
            infoCol.addView(
                metaRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(context, 2) }
            )
            infoCol.addView(
                simBadge,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(context, 4) }
            )
            cardView.addView(
                infoCol,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(context, 12)
                    marginEnd = UiKit.dp(context, 6)
                }
            )

            // 48dp minimum touch target circular call button
            val quickCall = ImageButton(context).apply {
                val btnSize = UiKit.dp(context, 48)
                minimumWidth = btnSize
                minimumHeight = btnSize
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(
                    UiKit.tintedIcon(context, R.drawable.ic_phone, context.getColor(R.color.call_green), 20)
                )
                background = UiKit.rippleOval(
                    context,
                    context.getColor(R.color.call_green_container),
                    context.getColor(R.color.call_green)
                )
                UiMotion.pressFeedback(this)
            }
            cardView.addView(
                quickCall,
                LinearLayout.LayoutParams(UiKit.dp(context, 48), UiKit.dp(context, 48))
            )

            wrapper = FrameLayout(context).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, UiKit.dp(context, 4), 0, UiKit.dp(context, 4))
                addView(
                    cardView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            holder = Holder(
                cardView, avatarInitial, avatarPhoto, title, countBadge, typeIcon, meta, simBadge, quickCall
            )
            wrapper.tag = holder
        }

        val isMissed = row.type == CallLog.Calls.MISSED_TYPE || row.type == CallLog.Calls.REJECTED_TYPE
        val typeLabel = when (row.type) {
            CallLog.Calls.INCOMING_TYPE -> "واردة"
            CallLog.Calls.OUTGOING_TYPE -> "صادرة"
            CallLog.Calls.MISSED_TYPE -> "فائتة"
            CallLog.Calls.REJECTED_TYPE -> "مرفوضة"
            CallLog.Calls.BLOCKED_TYPE -> "محظورة"
            else -> "مكالمة"
        }
        val (iconRes, iconColor) = when (row.type) {
            CallLog.Calls.INCOMING_TYPE -> R.drawable.ic_call_incoming to UiKit.themedColor(context, R.color.accent)
            CallLog.Calls.OUTGOING_TYPE -> R.drawable.ic_call_outgoing to context.getColor(R.color.call_green)
            CallLog.Calls.MISSED_TYPE -> R.drawable.ic_call_missed to context.getColor(R.color.call_red)
            CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE ->
                R.drawable.ic_call_missed to context.getColor(R.color.warning_amber)
            else -> R.drawable.ic_phone to context.getColor(R.color.on_surface_variant)
        }
        holder.typeIcon.setImageDrawable(UiKit.tintedIcon(context, iconRes, iconColor, 15))

        val display = row.name ?: row.number.ifBlank { "رقم مخفي" }
        holder.title.text = display
        holder.title.typeface = if (row.name == null) {
            UiKit.numeric(context, bold = true)
        } else {
            UiKit.arabic(context, bold = true)
        }
        holder.title.textDirection =
            if (row.name == null) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_INHERIT
        holder.title.setTextColor(
            context.getColor(if (isMissed) R.color.call_red else R.color.on_surface)
        )
        if (row.repeatCount > 1) {
            holder.countBadge.text = "×${row.repeatCount}"
            holder.countBadge.setTextColor(
                context.getColor(if (isMissed) R.color.call_red else R.color.accent)
            )
            holder.countBadge.background = UiKit.rounded(
                context,
                context.getColor(if (isMissed) R.color.call_red_container else R.color.accent_container),
                10f
            )
            holder.countBadge.visibility = View.VISIBLE
        } else {
            holder.countBadge.visibility = View.GONE
        }

        val seed = row.name ?: row.number
        holder.avatarInitial.background = UiKit.avatarGradient(context, seed)
        holder.avatarInitial.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(context, row.photoUri, holder.avatarPhoto, holder.avatarInitial)

        val whenText = UiKit.relativeTimeLabel(row.dateMillis)
        val duration = if (row.durationSeconds > 0) {
            " • " + CallDuration.format(row.durationSeconds * 1000L)
        } else {
            ""
        }
        holder.meta.text = "$typeLabel • $whenText$duration"

        val badgeText = when {
            row.isBlocked && !row.simLabel.isNullOrBlank() -> "محظور • ${row.simLabel}"
            row.isBlocked -> "محظور"
            else -> row.simLabel
        }
        if (!badgeText.isNullOrBlank()) {
            holder.simBadge.text = badgeText
            holder.simBadge.setTextColor(
                if (row.isBlocked) context.getColor(R.color.call_red) else UiKit.themedColor(context, R.color.accent)
            )
            holder.simBadge.background = UiKit.rounded(
                context,
                if (row.isBlocked) context.getColor(R.color.call_red_container) else UiKit.themedColor(context, R.color.accent_container),
                8f
            )
            holder.simBadge.visibility = View.VISIBLE
        } else {
            holder.simBadge.visibility = View.GONE
        }

        val sanitized = NumberSanitizer.sanitize(row.number)
        if (NumberSanitizer.isDialable(sanitized)) {
            holder.quickCall.visibility = View.VISIBLE
            holder.quickCall.contentDescription = "اتصال بـ $display"
            holder.quickCall.setOnClickListener {
                UiKit.tapHaptic(it)
                onQuickCall(row, sanitized)
            }
        } else {
            holder.quickCall.visibility = View.GONE
        }

        holder.cardView.setOnClickListener {
            UiKit.tapHaptic(it)
            onRowTap(row, sanitized)
        }
        holder.cardView.setOnLongClickListener {
            if (onRowLongPress != null) {
                UiKit.tapHaptic(it)
                onRowLongPress.invoke(row, sanitized)
                true
            } else {
                false
            }
        }
        holder.cardView.contentDescription = buildString {
            append("$display، $typeLabel، $whenText")
            if (row.repeatCount > 1) append("، ${row.repeatCount} مكالمات")
        }
        return wrapper
    }
}

/**
 * Sticky ListView adapter for contacts with async LRU-cached photos
 * and a 48dp quick-call button on every row.
 */
class ContactAdapter(
    private val context: Context,
    private val onRowTap: (ContactRow) -> Unit,
    private val onQuickCall: (ContactRow, String) -> Unit
) : BaseAdapter() {

    private var rows: List<ContactRow> = emptyList()
    private var favoriteKeys: Set<String> = emptySet()
    private var speedDialByNumber: Map<String, String> = emptyMap()
    private var notesByNumber: Map<String, DailyCallStore.NoteEntry> = emptyMap()

    fun update(
        newRows: List<ContactRow>,
        favorites: Set<String> = favoriteKeys,
        speedDials: Map<String, String> = speedDialByNumber,
        notes: Map<String, DailyCallStore.NoteEntry> = notesByNumber
    ) {
        rows = newRows
        favoriteKeys = favorites
        speedDialByNumber = speedDials
        notesByNumber = notes
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): ContactRow = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    private class Holder(
        val cardView: LinearLayout,
        val photo: ImageView,
        val avatar: TextView,
        val name: TextView,
        val starIcon: ImageView,
        val speedBadge: TextView,
        val number: TextView,
        val source: TextView,
        val notePreview: TextView,
        val quickCall: ImageButton
    )

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = rows[position]
        val wrapper: View
        val holder: Holder
        if (convertView != null && convertView.tag is Holder) {
            wrapper = convertView
            holder = convertView.tag as Holder
        } else {
            val cardView = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
                background = UiKit.rippleRect(
                    context,
                    context.getColor(R.color.surface_elevated),
                    20f,
                    UiKit.themedColor(context, R.color.accent_ripple),
                    context.getColor(R.color.stroke_subtle),
                    1f
                )
                setPadding(
                    UiKit.dp(context, 14),
                    UiKit.dp(context, 12),
                    UiKit.dp(context, 10),
                    UiKit.dp(context, 12)
                )
                UiMotion.pressFeedback(this)
            }

            val avatarBox = FrameLayout(context)
            val avSize = UiKit.dp(context, 48)
            val avatar = TextView(context).apply {
                textSize = 18f
                typeface = UiKit.arabic(context, bold = true)
                gravity = Gravity.CENTER
                setTextColor(context.getColor(R.color.on_call_action))
            }
            val photo = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiKit.oval(context, context.getColor(R.color.surface_variant))
                clipToOutline = true
                visibility = View.GONE
            }
            avatarBox.addView(avatar, FrameLayout.LayoutParams(avSize, avSize))
            avatarBox.addView(photo, FrameLayout.LayoutParams(avSize, avSize))
            cardView.addView(avatarBox, LinearLayout.LayoutParams(avSize, avSize))

            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val nameRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
            }
            val name = TextView(context).apply {
                textSize = 16f
                typeface = UiKit.arabic(context, bold = true)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextColor(context.getColor(R.color.on_surface))
            }
            val starIcon = ImageView(context).apply {
                setImageDrawable(
                    UiKit.tintedIcon(context, R.drawable.ic_star, context.getColor(R.color.warning_amber), 15)
                )
                contentDescription = "مفضلة"
                visibility = View.GONE
            }
            val speedBadge = TextView(context).apply {
                textSize = 10.5f
                typeface = UiKit.numeric(context, bold = true)
                setTextColor(UiKit.themedColor(context, R.color.accent))
                background = UiKit.rounded(context, UiKit.themedColor(context, R.color.accent_container), 8f)
                setPadding(
                    UiKit.dp(context, 6),
                    UiKit.dp(context, 1),
                    UiKit.dp(context, 6),
                    UiKit.dp(context, 1)
                )
                maxLines = 1
                visibility = View.GONE
            }
            nameRow.addView(
                name,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            nameRow.addView(
                starIcon,
                LinearLayout.LayoutParams(UiKit.dp(context, 15), UiKit.dp(context, 15)).apply {
                    marginStart = UiKit.dp(context, 6)
                }
            )
            nameRow.addView(
                speedBadge,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = UiKit.dp(context, 6) }
            )
            val number = TextView(context).apply {
                textSize = 13f
                typeface = UiKit.numeric(context, bold = false)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                textDirection = View.TEXT_DIRECTION_LTR
                setTextColor(context.getColor(R.color.on_surface_variant))
            }
            val source = TextView(context).apply {
                textSize = 11.5f
                typeface = UiKit.arabic(context, bold = false)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextColor(context.getColor(R.color.accent))
                visibility = View.GONE
            }
            val notePreview = TextView(context).apply {
                textSize = 11.5f
                typeface = UiKit.arabic(context, bold = false)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextColor(context.getColor(R.color.on_surface_variant))
                visibility = View.GONE
            }
            texts.addView(nameRow)
            texts.addView(number)
            texts.addView(source)
            texts.addView(notePreview)
            cardView.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = UiKit.dp(context, 12)
                    marginEnd = UiKit.dp(context, 6)
                }
            )

            val quickCall = ImageButton(context).apply {
                val btnSize = UiKit.dp(context, 48)
                minimumWidth = btnSize
                minimumHeight = btnSize
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(
                    UiKit.tintedIcon(context, R.drawable.ic_phone, context.getColor(R.color.call_green), 20)
                )
                background = UiKit.rippleOval(
                    context,
                    context.getColor(R.color.call_green_container),
                    context.getColor(R.color.call_green)
                )
                UiMotion.pressFeedback(this)
            }
            cardView.addView(
                quickCall,
                LinearLayout.LayoutParams(UiKit.dp(context, 48), UiKit.dp(context, 48))
            )

            wrapper = FrameLayout(context).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, UiKit.dp(context, 4), 0, UiKit.dp(context, 4))
                addView(
                    cardView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            holder = Holder(
                cardView, photo, avatar, name, starIcon, speedBadge, number, source, notePreview, quickCall
            )
            wrapper.tag = holder
        }

        val key = DailyCallStore.normalizeKey(row.number)
        val isFav = row.isStarred || (key.isNotEmpty() && key in favoriteKeys)
        val speedDigit = if (key.isNotEmpty()) speedDialByNumber[key] else null
        val notePreviewText = if (key.isNotEmpty()) {
            DailyCallStore.formatNotePreview(notesByNumber[key])
        } else {
            null
        }

        holder.avatar.background = UiKit.avatarGradient(context, row.name)
        holder.avatar.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(context, row.photoUri, holder.photo, holder.avatar)
        holder.photo.contentDescription = "صورة ${row.name}"
        holder.name.text = row.name
        holder.starIcon.visibility = if (isFav) View.VISIBLE else View.GONE
        if (!speedDigit.isNullOrBlank()) {
            holder.speedBadge.text = "سريع $speedDigit"
            holder.speedBadge.visibility = View.VISIBLE
        } else {
            holder.speedBadge.visibility = View.GONE
        }
        holder.number.text = row.number
        val sourceText = buildString {
            append(ContactSources.label(row.source))
            row.typeLabel?.takeIf { it.isNotBlank() }?.let { append(" • "); append(it) }
        }
        holder.source.text = sourceText
        holder.source.visibility = View.VISIBLE
        if (!notePreviewText.isNullOrBlank()) {
            holder.notePreview.text = notePreviewText
            holder.notePreview.visibility = View.VISIBLE
        } else {
            holder.notePreview.visibility = View.GONE
        }

        val sanitized = NumberSanitizer.sanitize(row.number)
        if (NumberSanitizer.isDialable(sanitized)) {
            holder.quickCall.visibility = View.VISIBLE
            holder.quickCall.contentDescription = "اتصال بـ ${row.name}"
            holder.quickCall.setOnClickListener {
                UiKit.tapHaptic(it)
                onQuickCall(row, sanitized)
            }
        } else {
            holder.quickCall.visibility = View.GONE
        }

        holder.cardView.setOnClickListener {
            UiKit.tapHaptic(it)
            onRowTap(row)
        }
        holder.cardView.contentDescription = "${row.name}، ${row.number}، ${ContactSources.label(row.source)}"
        return wrapper
    }
}
