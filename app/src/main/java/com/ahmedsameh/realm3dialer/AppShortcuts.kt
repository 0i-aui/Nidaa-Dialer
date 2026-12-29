package com.ahmedsameh.realm3dialer

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon

/**
 * Dynamic & pinned Home Screen shortcuts for direct 1-tap access to
 * the **Messages** tab and **Call Recordings** screen.
 */
object AppShortcuts {

    const val ACTION_OPEN_MESSAGES = "com.ahmedsameh.realm3dialer.action.OPEN_MESSAGES"
    const val ACTION_OPEN_RECORDINGS = "com.ahmedsameh.realm3dialer.action.OPEN_RECORDINGS"
    const val SHORTCUT_ID_MESSAGES = "shortcut_messages"
    const val SHORTCUT_ID_RECORDINGS = "shortcut_recordings"

    fun publishDynamicShortcuts(context: Context) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching {
            manager.dynamicShortcuts = listOf(
                buildMessagesShortcut(context),
                buildRecordingsShortcut(context)
            )
        }
    }

    fun pinMessagesShortcut(context: Context): String =
        pin(context, buildMessagesShortcut(context), "الرسائل")

    fun pinRecordingsShortcut(context: Context): String =
        pin(context, buildRecordingsShortcut(context), "تسجيلات المكالمات")

    private fun pin(context: Context, info: ShortcutInfo, label: String): String {
        val manager = context.getSystemService(ShortcutManager::class.java)
            ?: return "ميزة الاختصارات غير مدعومة على هذا الجهاز."
        if (!manager.isRequestPinShortcutSupported) {
            return "الواجهة الحالية لا تدعم تثبيت الاختصارات — اضغط مطوّلًا على أيقونة «نداء» للوصول لـ $label."
        }
        val requested = runCatching {
            manager.requestPinShortcut(info, null)
        }.getOrDefault(false)
        return if (requested) {
            "تم إرسال طلب إضافة اختصار «$label» للشاشة الرئيسية."
        } else {
            "تعذّر تثبيت الاختصار الآن — جرّب الضغط المطوّل على أيقونة «نداء»."
        }
    }

    private fun buildMessagesShortcut(context: Context): ShortcutInfo =
        ShortcutInfo.Builder(context, SHORTCUT_ID_MESSAGES)
            .setShortLabel(context.getString(R.string.shortcut_messages_short))
            .setLongLabel(context.getString(R.string.shortcut_messages_long))
            .setIcon(renderShortcutIcon(context, R.drawable.ic_message, context.getColor(R.color.accent)))
            .setIntent(
                Intent(ACTION_OPEN_MESSAGES, null, context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            )
            .build()

    private fun buildRecordingsShortcut(context: Context): ShortcutInfo =
        ShortcutInfo.Builder(context, SHORTCUT_ID_RECORDINGS)
            .setShortLabel(context.getString(R.string.shortcut_recordings_short))
            .setLongLabel(context.getString(R.string.shortcut_recordings_long))
            .setIcon(renderShortcutIcon(context, R.drawable.ic_tab_recordings, context.getColor(R.color.call_red)))
            .setIntent(
                Intent(ACTION_OPEN_RECORDINGS, null, context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            )
            .build()

    /** Renders a crisp high-resolution rounded badge icon for launcher home screens. */
    private fun renderShortcutIcon(context: Context, iconRes: Int, bgColor: Int): Icon {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawCircle(size / 2f, size / 2f, size * 0.48f, paint)
        val drawable = context.getDrawable(iconRes)?.mutate()
        if (drawable != null) {
            drawable.setTint(Color.WHITE)
            val pad = (size * 0.25f).toInt()
            drawable.setBounds(pad, pad, size - pad, size - pad)
            drawable.draw(canvas)
        }
        return Icon.createWithBitmap(bmp)
    }
}
