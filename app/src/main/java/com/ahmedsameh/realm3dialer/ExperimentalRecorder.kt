package com.ahmedsameh.realm3dialer

import android.content.Context

data class RecordingStatus(
    val state: String,
    val detail: String,
    val filePath: String? = null
)

/**
 * Recording is intentionally NOT implemented in this MVP revision.
 *
 * Per Instinct's review (Pachat seq 262) and Muse's adopted constraints
 * (seq 263): the default-dialer role and RECORD_AUDIO do not by themselves
 * grant access to both sides of a call on Android 10+, so no recording code
 * ships until a valid access path is established, together with a consent
 * flow, target-jurisdiction review, and a storage / retention / deletion
 * plan for any recording file. This class therefore keeps only an explicit
 * toggle/status surface: [start] never creates a file and never claims a
 * recording happened. The RECORD_AUDIO permission is not requested either.
 */
class ExperimentalRecorder(context: Context) {
    @Suppress("UNUSED_PARAMETER")
    private val appContext = context.applicationContext

    @Volatile
    var status: RecordingStatus = RecordingStatus(
        state = "not_started",
        detail = "التسجيل مطفي افتراضيًا وغير نشط في هذه النسخة؛ لا يوجد كود تسجيل " +
            "فعلي بانتظار تحديد مسار وصول صوت المكالمة وقرار الموافقة والتخزين."
    )
        private set

    @Volatile
    var isRecording: Boolean = false
        private set

    @Synchronized
    fun start(): RecordingStatus {
        status = RecordingStatus(
            state = "not_available_pending_access_path",
            detail = "التسجيل غير متاح فعليًا في هذه النسخة: التبديل وحده لا يبدأ أي تسجيل. " +
                "لن يُفعَّل التسجيل إلا بعد إثبات مسار وصول صوت المكالمة واعتماد خطة " +
                "الموافقة والتخزين على الجهاز والحذف وقرار أحمد في seq 263."
        )
        return status
    }

    @Synchronized
    fun stop(): RecordingStatus = status

    @Synchronized
    fun stopIfRecording(): RecordingStatus = status
}
