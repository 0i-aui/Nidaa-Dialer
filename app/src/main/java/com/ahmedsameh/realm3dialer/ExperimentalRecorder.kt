package com.ahmedsameh.realm3dialer

import android.content.Context
import android.media.MediaRecorder
import java.io.File

data class RecordingStatus(
    val state: String,
    val detail: String,
    val filePath: String? = null
)

/**
 * Experimental VOICE_CALL recording.
 *
 * On Android 10 / ColorOS this may fail to start, record silence, or record
 * only one side. The status therefore never claims verified success: even a
 * successfully started recorder is reported as "started_unverified" until a
 * human listens to the file on the target device. Files stay in the app's
 * own external-files directory (recordings/ below it). Nothing is uploaded.
 */
class ExperimentalRecorder(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    var status: RecordingStatus = RecordingStatus(
        state = "not_started",
        detail = "لم يبدأ التسجيل التجريبي بعد."
    )
        private set

    @Volatile
    var isRecording: Boolean = false
        private set

    private var recorder: MediaRecorder? = null

    @Synchronized
    fun start(): RecordingStatus {
        if (isRecording) return status
        val baseDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        val dir = File(baseDir, RECORDINGS_DIR)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "call-${System.currentTimeMillis()}.m4a")
        val mr = MediaRecorder()
        return try {
            mr.setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            isRecording = true
            status = RecordingStatus(
                state = "started_unverified",
                detail = "بدأ التسجيل التجريبي لكنه غير متحقق منه على هذا الجهاز؛ " +
                    "قد يكون صامتًا أو من طرف واحد. شغّل الملف واسمعه بنفسك قبل اعتباره ناجحًا.",
                filePath = file.absolutePath
            )
            status
        } catch (e: Exception) {
            try {
                mr.reset()
            } catch (_: Exception) {
            }
            try {
                mr.release()
            } catch (_: Exception) {
            }
            recorder = null
            isRecording = false
            val reason = e.message?.let { ": $it" } ?: ""
            status = RecordingStatus(
                state = "failed",
                detail = "فشل بدء التسجيل التجريبي (${e.javaClass.simpleName}$reason). " +
                    "لن يتم ادعاء نجاح التسجيل.",
                filePath = file.absolutePath
            )
            status
        }
    }

    @Synchronized
    fun stop(): RecordingStatus {
        val mr = recorder ?: return status
        val path = status.filePath
        val finalStatus = try {
            mr.stop()
            val recorded = path?.let { File(it).length() > 0 } ?: false
            if (recorded) {
                RecordingStatus(
                    state = "stopped_unverified",
                    detail = "توقف المسجّل ويوجد ملف، لكن محتوى الصوت غير متحقق منه؛ " +
                        "استمع إلى الملف كاملًا قبل اعتباره تسجيلًا ناجحًا.",
                    filePath = path
                )
            } else {
                RecordingStatus(
                    state = "failed",
                    detail = "توقف المسجّل لكن الملف فارغ أو مفقود؛ التسجيل لم ينجح.",
                    filePath = path
                )
            }
        } catch (e: Exception) {
            RecordingStatus(
                state = "failed",
                detail = "فشل إيقاف التسجيل التجريبي (${e.javaClass.simpleName}). " +
                    "قد يكون الملف تالفًا؛ لا تعتبره ناجحًا.",
                filePath = path
            )
        } finally {
            try {
                mr.release()
            } catch (_: Exception) {
            }
            recorder = null
            isRecording = false
        }
        status = finalStatus
        return status
    }

    @Synchronized
    fun stopIfRecording(): RecordingStatus = if (isRecording) stop() else status

    private companion object {
        const val RECORDINGS_DIR = "recordings"
    }
}
