package com.nidaa.dialer

import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * True 3D rolling horizontal prism/cube row view.
 *
 * Renders its single [faceContent] child twice through mathematically exact
 * [Camera] perspective matrices hinged along the shared cube seam:
 * - At viewport center (tilt = 0°): flat, bright slate-black front face.
 * - Below center (tilt < 0°): front face tilts away downward while the top
 *   adjacent face folds seamlessly into view above it (hexagonal prism silhouette).
 * - Above center (tilt > 0°): front face tilts away upward while the bottom
 *   adjacent face folds seamlessly into view below it.
 *
 * All Camera/Matrix/Paint objects are pre-allocated for silky 60fps scrolling
 * on Android 10 (API 29) with zero per-frame allocations.
 */
class CubePrismRowView(context: Context) : FrameLayout(context) {

    private val camera = Camera()
    private val faceMatrix = Matrix()
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = UiKit.dpF(context, 1.1f)
        color = Color.argb(95, 255, 255, 255)
    }
    private val faceRect = RectF()
    private val camZ = -maxOf(18f, context.resources.displayMetrics.density * 12f)

    /** Rotation around X-axis in degrees: negative below center, positive above. */
    var tiltDeg: Float = 0f
        set(value) {
            val clamped = value.coerceIn(-46f, 46f)
            if (abs(field - clamped) < 0.25f) return
            field = clamped
            invalidate()
        }

    init {
        clipChildren = true
        clipToPadding = true
    }

    /** Updates [tiltDeg] from this row's vertical offset relative to [listView]. */
    fun updateTiltForViewport(listView: ListView) {
        val listHeight = listView.height
        if (listHeight <= 0 || height <= 0) return
        val viewportCenter = listHeight / 2f
        val rowCenter = top + height / 2f
        val norm = ((rowCenter - viewportCenter) / (listHeight / 2f)).coerceIn(-1.0f, 1.0f)
        tiltDeg = -norm * 42f
    }

    override fun dispatchDraw(canvas: Canvas) {
        val child = if (childCount > 0) getChildAt(0) else null
        if (child == null || child.width <= 0 || child.height <= 0 || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }

        // Clip strictly to this row's container bounds so angled faces never bleed
        // across adjacent rows, filter chips, or trigger HWUI dirty-rect black tiles.
        val outerSave = canvas.save()
        canvas.clipRect(0, 0, width, height)

        val cx = width / 2f
        val cy = height / 2f
        val faceH = child.height.toFloat()
        val halfH = faceH / 2f
        val r = halfH
        val absTiltRad = Math.toRadians(abs(tiltDeg).toDouble())
        val pullbackZ = r * (cos(absTiltRad) + sin(absTiltRad) - 1.0).toFloat() * 0.45f

        val left = child.left.toFloat()
        val topY = child.top.toFloat()
        val right = child.right.toFloat()
        val bottomY = child.bottom.toFloat()
        faceRect.set(left, topY, right, bottomY)

        val drawingTime = drawingTime
        val showAdjacent = abs(tiltDeg) > 3.0f

        if (showAdjacent) {
            val adjacentDeg = if (tiltDeg < 0f) tiltDeg + 90f else tiltDeg - 90f
            drawFacePass(canvas, child, drawingTime, cx, cy, r, pullbackZ, adjacentDeg, isAdjacent = true)
        }

        drawFacePass(canvas, child, drawingTime, cx, cy, r, pullbackZ, tiltDeg, isAdjacent = false)

        // Subtle crisp metallic highlight line along the closest shared hinge seam
        if (showAdjacent) {
            val seamY = if (tiltDeg < 0f) topY else bottomY
            camera.save()
            camera.setLocation(0f, 0f, camZ)
            camera.translate(0f, 0f, r + pullbackZ)
            camera.rotateX(tiltDeg)
            camera.translate(0f, 0f, -r)
            camera.getMatrix(faceMatrix)
            camera.restore()
            faceMatrix.preTranslate(-cx, -cy)
            faceMatrix.postTranslate(cx, cy)

            val save = canvas.save()
            canvas.concat(faceMatrix)
            seamPaint.alpha = (abs(sin(absTiltRad)) * 110).toInt().coerceIn(20, 100)
            canvas.drawLine(left, seamY, right, seamY, seamPaint)
            canvas.restoreToCount(save)
        }
        canvas.restoreToCount(outerSave)
    }

    private fun drawFacePass(
        canvas: Canvas,
        child: View,
        drawingTime: Long,
        cx: Float,
        cy: Float,
        r: Float,
        pullbackZ: Float,
        angleDeg: Float,
        isAdjacent: Boolean
    ) {
        camera.save()
        camera.setLocation(0f, 0f, camZ)
        camera.translate(0f, 0f, r + pullbackZ)
        camera.rotateX(angleDeg)
        camera.translate(0f, 0f, -r)
        camera.getMatrix(faceMatrix)
        camera.restore()
        faceMatrix.preTranslate(-cx, -cy)
        faceMatrix.postTranslate(cx, cy)

        val save = canvas.save()
        canvas.concat(faceMatrix)
        drawChild(canvas, child, drawingTime)

        // Angle-driven lighting: center row stays bright slate-graphite,
        // angled front & side faces shade naturally into deep obsidian black.
        val sinA = abs(sin(Math.toRadians(angleDeg.toDouble()))).toFloat()
        val shadeAlpha = if (isAdjacent) {
            (75f + sinA * 105f).toInt().coerceIn(60, 175)
        } else {
            (sinA * 125f).toInt().coerceIn(0, 130)
        }
        if (shadeAlpha > 2) {
            shadePaint.color = Color.argb(shadeAlpha, 0, 0, 0)
            canvas.drawRect(faceRect, shadePaint)
        }
        // Gentle specular sheen lift on the dead-center row facing the viewer
        if (!isAdjacent && sinA < 0.24f) {
            val liftAlpha = (((0.24f - sinA) / 0.24f) * 34f).toInt().coerceIn(0, 34)
            shadePaint.color = Color.argb(liftAlpha, 220, 232, 245)
            canvas.drawRect(faceRect, shadePaint)
        }
        canvas.restoreToCount(save)
    }
}

/**
 * Rolling 3D Cube / Prism contact list adapter matching the classic
 * Old Phone Dialer look: single-column wide dark glossy bars that physically
 * roll around their horizontal axis as the user scrolls, with Call on the
 * left, bold Name + LTR Number centered, and golden-yellow SMS on the right.
 */
class CubeContactsAdapter(
    private val context: Context,
    private val onRowTap: (ContactRow) -> Unit,
    private val onQuickCall: (ContactRow, String) -> Unit,
    private val onSms: (ContactRow, String) -> Unit
) : BaseAdapter() {

    private var rows: List<ContactRow> = emptyList()
    private var attachedList: ListView? = null

    fun attachListView(listView: ListView) {
        attachedList = listView
    }

    fun update(newRows: List<ContactRow>) {
        rows = newRows
        notifyDataSetChanged()
        attachedList?.post { refreshVisibleTilts(attachedList) }
    }

    /** Call synchronously from ListView's OnScrollListener for 60fps 3D roll. */
    fun refreshVisibleTilts(listView: ListView?) {
        val list = listView ?: return
        val count = list.childCount
        for (i in 0 until count) {
            val child = list.getChildAt(i)
            if (child is CubePrismRowView) {
                child.updateTiltForViewport(list)
            }
        }
    }

    /** Index letter for the vertical fast-scroll rail (supports Arabic & Latin). */
    fun indexSections(): List<Pair<String, Int>> {
        val seen = LinkedHashMap<String, Int>()
        rows.forEachIndexed { idx, row ->
            val ch = row.name.trim().firstOrNull() ?: return@forEachIndexed
            val key = when {
                ch.isLetter() -> ch.uppercaseChar().toString()
                ch.isDigit() -> "#"
                else -> "#"
            }
            if (!seen.containsKey(key)) {
                seen[key] = idx
            }
        }
        return seen.entries.map { it.key to it.value }
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): ContactRow = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    private class Holder(
        val prismRow: CubePrismRowView,
        val callBtn: ImageButton,
        val centerArea: LinearLayout,
        val name: TextView,
        val number: TextView,
        val smsBtn: ImageButton
    )

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = rows[position]
        val prismRow: CubePrismRowView
        val holder: Holder

        if (convertView is CubePrismRowView && convertView.tag is Holder) {
            prismRow = convertView
            holder = convertView.tag as Holder
        } else {
            prismRow = CubePrismRowView(context).apply {
                layoutParams = android.widget.AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    UiKit.dp(context, 78)
                )
            }

            // Glossy obsidian/slate 3D cube face bar (LTR so Call is left, SMS is right)
            val face = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                // Cache the flat face bar in a hardware layer so drawing the front
                // and adjacent cube faces through Camera perspective matrices is a
                // clean single GPU blit per face (prevents Mali/HWUI flicker).
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                setPadding(
                    UiKit.dp(context, 6),
                    UiKit.dp(context, 4),
                    UiKit.dp(context, 6),
                    UiKit.dp(context, 4)
                )
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.rgb(0x28, 0x2F, 0x3A),
                        Color.rgb(0x0E, 0x11, 0x16),
                        Color.rgb(0x16, 0x1B, 0x22)
                    )
                ).apply {
                    setStroke(UiKit.dp(context, 1).coerceAtLeast(1), Color.rgb(0x3B, 0x44, 0x52))
                }
            }

            // Left: Glossy silver-white vintage handset call button (48dp target)
            val callBtn = ImageButton(context).apply {
                val sz = UiKit.dp(context, 48)
                minimumWidth = sz
                minimumHeight = sz
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageResource(R.drawable.ic_phone_3d)
                background = UiKit.rippleOval(context, Color.TRANSPARENT, 0x44FFFFFF)
                UiMotion.pressFeedback(this)
            }
            face.addView(callBtn, LinearLayout.LayoutParams(UiKit.dp(context, 52), UiKit.dp(context, 52)))

            // Center: Name + LTR phone number (taps open contact details)
            val centerArea = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(UiKit.dp(context, 6), UiKit.dp(context, 2), UiKit.dp(context, 6), UiKit.dp(context, 2))
            }
            val name = TextView(context).apply {
                textSize = 16.5f
                typeface = UiKit.arabic(context, bold = true)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
            }
            val number = TextView(context).apply {
                textSize = 13f
                typeface = UiKit.numeric(context, bold = false)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                textDirection = View.TEXT_DIRECTION_LTR
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.rgb(0xE2, 0xE8, 0xF0))
            }
            centerArea.addView(
                name,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            centerArea.addView(
                number,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(context, 2) }
            )
            face.addView(
                centerArea,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )

            // Right: Golden-yellow 3D envelope SMS button (48dp target)
            val smsBtn = ImageButton(context).apply {
                val sz = UiKit.dp(context, 48)
                minimumWidth = sz
                minimumHeight = sz
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageResource(R.drawable.ic_mail_3d)
                background = UiKit.rippleOval(context, Color.TRANSPARENT, 0x44FFD43B)
                UiMotion.pressFeedback(this)
            }
            face.addView(smsBtn, LinearLayout.LayoutParams(UiKit.dp(context, 52), UiKit.dp(context, 52)))

            // Side horizontal margins leave breathing room for the 3D seam flare
            // and the right-side alphabet fast-scroll rail.
            prismRow.addView(
                face,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    UiKit.dp(context, 60),
                    Gravity.CENTER
                ).apply {
                    leftMargin = UiKit.dp(context, 4)
                    rightMargin = UiKit.dp(context, 28)
                }
            )
            holder = Holder(prismRow, callBtn, centerArea, name, number, smsBtn)
            prismRow.tag = holder
        }

        holder.name.text = row.name
        holder.number.text = row.number
        val sanitized = NumberSanitizer.sanitize(row.number)
        val dialable = NumberSanitizer.isDialable(sanitized)

        holder.callBtn.isEnabled = dialable
        holder.callBtn.alpha = if (dialable) 1f else 0.4f
        holder.callBtn.contentDescription = "اتصال بـ ${row.name}"
        holder.callBtn.setOnClickListener {
            if (!dialable) return@setOnClickListener
            UiKit.tapHaptic(it)
            onQuickCall(row, sanitized)
        }

        holder.smsBtn.isEnabled = dialable
        holder.smsBtn.alpha = if (dialable) 1f else 0.4f
        holder.smsBtn.contentDescription = "رسالة إلى ${row.name}"
        holder.smsBtn.setOnClickListener {
            if (!dialable) return@setOnClickListener
            UiKit.tapHaptic(it)
            onSms(row, sanitized)
        }

        holder.centerArea.contentDescription = "${row.name}، ${row.number}، عرض التفاصيل"
        holder.centerArea.setOnClickListener {
            UiKit.tapHaptic(it)
            onRowTap(row)
        }

        // Apply accurate initial 3D tilt synchronously when measured to avoid recycled flash
        val list = (parent as? ListView) ?: attachedList
        if (list != null) {
            if (prismRow.height > 0 && list.height > 0) {
                prismRow.updateTiltForViewport(list)
            } else {
                prismRow.postOnAnimation { prismRow.updateTiltForViewport(list) }
            }
        }
        return prismRow
    }
}

/**
 * Slim vertical alphabet fast-scroll rail docked alongside the rolling cube
 * contacts list. Supports tap and smooth drag scrubbing with haptic ticks.
 */
class AlphabetIndexRail(
    context: Context,
    private val onLetterSelected: (letter: String, position: Int) -> Unit,
    private val onScrubEnd: () -> Unit
) : View(context) {

    private var sections: List<Pair<String, Int>> = emptyList()
    private var activeIndex = -1
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = UiKit.arabic(context, bold = true)
        color = context.getColor(R.color.on_surface_variant)
    }
    private val activeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiKit.themedColor(context, R.color.accent)
    }

    fun setSections(newSections: List<Pair<String, Int>>) {
        sections = newSections
        activeIndex = -1
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (sections.isEmpty() || width <= 0 || height <= 0) return

        val padV = UiKit.dpF(context, 6f)
        val usableH = (height - padV * 2f).coerceAtLeast(1f)
        val step = usableH / sections.size.toFloat()
        val fontPx = (step * 0.68f).coerceIn(UiKit.dpF(context, 8.5f), UiKit.dpF(context, 12.5f))
        textPaint.textSize = fontPx
        val cx = width / 2f
        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f

        sections.forEachIndexed { index, (letter, _) ->
            val cy = padV + step * (index + 0.5f)
            if (index == activeIndex) {
                canvas.drawCircle(cx, cy, minOf(width / 2f - 2f, step * 0.58f).coerceAtLeast(8f), activeBgPaint)
                textPaint.color = Color.WHITE
            } else {
                textPaint.color = context.getColor(R.color.on_surface_variant)
            }
            canvas.drawText(letter, cx, cy + baselineOffset, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (sections.isEmpty() || height <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val padV = UiKit.dpF(context, 6f)
                val usableH = (height - padV * 2f).coerceAtLeast(1f)
                val ratio = ((event.y - padV) / usableH).coerceIn(0f, 0.999f)
                val idx = (ratio * sections.size).toInt().coerceIn(0, sections.lastIndex)
                if (idx != activeIndex) {
                    activeIndex = idx
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val (letter, pos) = sections[idx]
                    onLetterSelected(letter, pos)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeIndex = -1
                onScrubEnd()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
