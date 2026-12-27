package com.ahmedsameh.realm3dialer

import android.content.Context
import android.graphics.drawable.Drawable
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
    val photoUri: Uri? = null
)

data class ContactRow(
    val name: String,
    val number: String,
    val photoUri: Uri?,
    val isFavorite: Boolean = false
)

/**
 * Sticky ListView adapter for call history.
 * Performance: caches tinted call-type drawables and updates avatar gradients
 * in place so flinging through hundreds of calls causes zero allocations.
 */
class RecentAdapter(
    private val context: Context,
    private val onRowTap: (RecentRow, String) -> Unit,
    private val onQuickCall: (RecentRow, String) -> Unit,
    private val onRowLongTap: ((RecentRow, String) -> Unit)? = null
) : BaseAdapter() {

    private var rows: List<RecentRow> = emptyList()

    private val incomingIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_call_incoming, context.getColor(R.color.accent), 15)
    private val outgoingIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_call_outgoing, context.getColor(R.color.call_green), 15)
    private val missedIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_call_missed, context.getColor(R.color.call_red), 15)
    private val rejectedIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_call_missed, context.getColor(R.color.warning_amber), 15)
    private val defaultIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_phone, context.getColor(R.color.on_surface_variant), 15)
    private val callGreenColor = context.getColor(R.color.call_green)
    private val callRedColor = context.getColor(R.color.call_red)
    private val onSurfaceColor = context.getColor(R.color.on_surface)
    private val arabicBold = UiKit.arabic(context, bold = true)
    private val numericBold = UiKit.numeric(context, bold = true)

    fun update(newRows: List<RecentRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): RecentRow = rows[position]
    override fun getItemId(position: Int): Long {
        val r = rows[position]
        return (r.number.hashCode().toLong() shl 32) xor r.dateMillis
    }

    private class Holder(
        val cardView: LinearLayout,
        val avatarInitial: TextView,
        val avatarPhoto: ImageView,
        val title: TextView,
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
                    context.getColor(R.color.accent_ripple),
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
                typeface = arabicBold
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
            val title = TextView(context).apply {
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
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
                typeface = arabicBold
                setTextColor(context.getColor(R.color.accent))
                background = UiKit.rounded(context, context.getColor(R.color.accent_container), 8f)
                setPadding(
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1),
                    UiKit.dp(context, 7),
                    UiKit.dp(context, 1)
                )
                maxLines = 1
                visibility = View.GONE
            }
            infoCol.addView(title)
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
                    UiKit.tintedIcon(context, R.drawable.ic_phone, callGreenColor, 20)
                )
                background = UiKit.rippleOval(
                    context,
                    context.getColor(R.color.call_green_container),
                    callGreenColor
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
                cardView, avatarInitial, avatarPhoto, title, typeIcon, meta, simBadge, quickCall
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
        val icon = when (row.type) {
            CallLog.Calls.INCOMING_TYPE -> incomingIcon
            CallLog.Calls.OUTGOING_TYPE -> outgoingIcon
            CallLog.Calls.MISSED_TYPE -> missedIcon
            CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> rejectedIcon
            else -> defaultIcon
        }
        holder.typeIcon.setImageDrawable(icon)

        val display = row.name ?: row.number.ifBlank { "رقم مخفي" }
        holder.title.text = display
        holder.title.typeface = if (row.name == null) numericBold else arabicBold
        holder.title.textDirection =
            if (row.name == null) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_INHERIT
        holder.title.setTextColor(if (isMissed) callRedColor else onSurfaceColor)

        val seed = row.name ?: row.number
        UiKit.applyAvatarGradient(holder.avatarInitial, seed)
        holder.avatarInitial.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(context, row.photoUri, holder.avatarPhoto, holder.avatarInitial)

        val whenText = UiKit.relativeTimeLabel(row.dateMillis)
        val duration = if (row.durationSeconds > 0) {
            " • " + CallDuration.format(row.durationSeconds * 1000L)
        } else {
            ""
        }
        holder.meta.text = "$typeLabel • $whenText$duration"

        if (!row.simLabel.isNullOrBlank()) {
            holder.simBadge.text = row.simLabel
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
            val cb = onRowLongTap ?: return@setOnLongClickListener false
            UiKit.tapHaptic(it)
            cb(row, sanitized)
            true
        }
        holder.cardView.contentDescription = "$display، $typeLabel، $whenText"
        return wrapper
    }
}

/**
 * Sticky ListView adapter for contacts with zero-allocation scroll recycling
 * and a 48dp quick-call button on every row.
 */
class ContactAdapter(
    private val context: Context,
    private val onRowTap: (ContactRow) -> Unit,
    private val onQuickCall: (ContactRow, String) -> Unit,
    private val onRowLongTap: ((ContactRow) -> Unit)? = null
) : BaseAdapter() {

    private var rows: List<ContactRow> = emptyList()
    private val callGreenColor = context.getColor(R.color.call_green)
    private val warningAmberColor = context.getColor(R.color.warning_amber)
    private val starIcon: Drawable? =
        UiKit.tintedIcon(context, R.drawable.ic_star, warningAmberColor, 15)
    private val arabicBold = UiKit.arabic(context, bold = true)
    private val numericRegular = UiKit.numeric(context, bold = false)

    fun update(newRows: List<ContactRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): ContactRow = rows[position]
    override fun getItemId(position: Int): Long {
        val r = rows[position]
        return (r.name.hashCode().toLong() shl 32) xor r.number.hashCode().toLong()
    }

    private class Holder(
        val cardView: LinearLayout,
        val photo: ImageView,
        val avatar: TextView,
        val name: TextView,
        val starBadge: ImageView,
        val number: TextView,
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
                    context.getColor(R.color.accent_ripple),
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
                typeface = arabicBold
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
                typeface = arabicBold
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextColor(context.getColor(R.color.on_surface))
            }
            val starBadge = ImageView(context).apply {
                setImageDrawable(starIcon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                visibility = View.GONE
                contentDescription = "مفضلة"
            }
            nameRow.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            nameRow.addView(
                starBadge,
                LinearLayout.LayoutParams(UiKit.dp(context, 15), UiKit.dp(context, 15)).apply {
                    marginStart = UiKit.dp(context, 5)
                }
            )
            val number = TextView(context).apply {
                textSize = 13f
                typeface = numericRegular
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                textDirection = View.TEXT_DIRECTION_LTR
                setTextColor(context.getColor(R.color.on_surface_variant))
            }
            texts.addView(nameRow)
            texts.addView(number)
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
                    UiKit.tintedIcon(context, R.drawable.ic_phone, callGreenColor, 20)
                )
                background = UiKit.rippleOval(
                    context,
                    context.getColor(R.color.call_green_container),
                    callGreenColor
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
            holder = Holder(cardView, photo, avatar, name, starBadge, number, quickCall)
            wrapper.tag = holder
        }

        UiKit.applyAvatarGradient(holder.avatar, row.name)
        holder.avatar.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(context, row.photoUri, holder.photo, holder.avatar)
        holder.photo.contentDescription = "صورة ${row.name}"
        holder.name.text = row.name
        holder.starBadge.visibility = if (row.isFavorite) View.VISIBLE else View.GONE
        holder.number.text = row.number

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
        holder.cardView.setOnLongClickListener {
            val cb = onRowLongTap ?: return@setOnLongClickListener false
            UiKit.tapHaptic(it)
            cb(row)
            true
        }
        holder.cardView.contentDescription = "${row.name}، ${row.number}"
        return wrapper
    }
}
