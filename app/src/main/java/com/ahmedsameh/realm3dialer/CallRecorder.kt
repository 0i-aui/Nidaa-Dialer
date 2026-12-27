package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Visible, on-device recorder with an app-private default and optional SAF folder. */
object CallRecorder {
    data class RecordingFile(
        val file: File?,
        val uri: Uri?,
        val name: String,
        val lastModifiedMillis: Long,
        val sizeBytes: Long
    ) {
        val key: String get() = uri?.toString() ?: file?.absolutePath.orEmpty()
    }

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var startElapsedMillis: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var activeSourceLabel: String? = null
        private set

    private var recorder: MediaRecorder? = null
    private var activeFile: File? = null
    private var activeUri: Uri? = null
    private var activeDescriptor: ParcelFileDescriptor? = null

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recordingsDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return File(base, "Recordings").apply { if (!exists()) mkdirs() }
    }

    fun selectedFolderUri(context: Context): Uri? =
        DialPrefs(context).recordingsTreeUri?.let(Uri::parse)

    fun selectedFolderLabel(context: Context): String =
        if (selectedFolderUri(context) == null) "مجلد التطبيق (افتراضي)" else "مجلد مخصص اختاره المستخدم"

    @Synchronized
    fun start(context: Context, number: String?): Boolean {
        if (isRecording) return true
        lastError = null
        if (!hasPermission(context)) {
            lastError = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            return false
        }

        val name = buildFileName(number, System.currentTimeMillis())
        val customUri = selectedFolderUri(context)
        var outputFile: File? = null
        var outputUri: Uri? = null
        var descriptor: ParcelFileDescriptor? = null
        try {
            if (customUri != null) {
                val tree = DocumentFile.fromTreeUri(context, customUri)
                    ?: throw IllegalStateException("المجلد المحدد غير متاح")
                val document = tree.createFile("audio/mp4", name)
                    ?: throw IllegalStateException("تعذر إنشاء ملف التسجيل")
                outputUri = document.uri
                descriptor = context.contentResolver.openFileDescriptor(outputUri, "w")
                    ?: throw IllegalStateException("تعذر فتح ملف التسجيل")
            } else {
                outputFile = File(recordingsDir(context), name)
            }

            val sources = listOf(
                MediaRecorder.AudioSource.VOICE_CALL to "خط المكالمة",
                MediaRecorder.AudioSource.VOICE_COMMUNICATION to "ميكروفون المكالمة",
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "ميكروفون واضح",
                MediaRecorder.AudioSource.MIC to "الميكروفون"
            )
            for ((source, label) in sources) {
                val candidate = createRecorder(source, outputFile, descriptor)
                if (candidate != null) {
                    recorder = candidate
                    activeFile = outputFile
                    activeUri = outputUri
                    activeDescriptor = descriptor
                    isRecording = true
                    startElapsedMillis = SystemClock.elapsedRealtime()
                    activeSourceLabel = label
                    CallSession.logDiagnostic("recorder started source=$source")
                    return true
                }
                outputFile?.takeIf { it.exists() }?.delete()
            }
            throw IllegalStateException("تعذّر بدء التسجيل على هذا الجهاز")
        } catch (e: Exception) {
            outputFile?.takeIf { it.exists() }?.delete()
            outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            lastError = e.message ?: "تعذّر بدء تسجيل المكالمة على هذا الجهاز."
            descriptor?.close()
            return false
        }
    }

    fun clearError() { lastError = null }

    private fun createRecorder(source: Int, file: File?, descriptor: ParcelFileDescriptor?): MediaRecorder? {
        @Suppress("DEPRECATION") val mr = MediaRecorder()
        return try {
            mr.setAudioSource(source)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioChannels(1)
            if (descriptor != null) mr.setOutputFile(descriptor.fileDescriptor) else mr.setOutputFile(file!!.absolutePath)
            mr.prepare()
            mr.start()
            mr
        } catch (_: Exception) {
            runCatching { mr.reset() }
            runCatching { mr.release() }
            null
        }
    }

    @Synchronized
    fun stop(): File? {
        val mr = recorder
        val file = activeFile
        val descriptor = activeDescriptor
        recorder = null
        activeFile = null
        activeUri = null
        activeDescriptor = null
        val wasRecording = isRecording
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null
        if (mr != null) {
            try { mr.stop() } catch (_: RuntimeException) {
                if (file != null && file.exists() && file.length() < 1024L) file.delete()
            } finally {
                runCatching { mr.reset() }
                runCatching { mr.release() }
            }
        }
        descriptor?.close()
        if (wasRecording) CallSession.logDiagnostic("recorder stopped")
        return if (file != null && file.exists() && file.length() > 0L) file else null
    }

    fun elapsedMillis(): Long = if (isRecording && startElapsedMillis > 0L) {
        (SystemClock.elapsedRealtime() - startElapsedMillis).coerceAtLeast(0L)
    } else 0L

    fun listRecordings(context: Context): List<RecordingFile> {
        val customUri = selectedFolderUri(context)
        if (customUri != null) {
            val tree = DocumentFile.fromTreeUri(context, customUri) ?: return emptyList()
            return tree.listFiles().filter { it.isFile && it.name?.endsWith(".m4a", true) == true && it.length() > 0L }
                .sortedByDescending { it.lastModified() }
                .map { RecordingFile(null, it.uri, it.name ?: "recording.m4a", it.lastModified(), it.length()) }
        }
        return recordingsDir(context).listFiles { f -> f.isFile && f.name.endsWith(".m4a", true) && f.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { RecordingFile(it, null, it.name, it.lastModified(), it.length()) }
            ?: emptyList()
    }

    fun readDurationMillis(context: Context, recording: RecordingFile): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            if (recording.uri != null) retriever.setDataSource(context, recording.uri)
            else retriever.setDataSource(recording.file!!.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) { 0L } finally { runCatching { retriever.release() } }
    }

    internal fun extractNumberFromFileName(fileName: String): String? {
        val stem = fileName.removeSuffix(".m4a").removeSuffix(".M4A")
        if (!stem.startsWith("call_")) return null
        val parts = stem.split('_', limit = 4)
        if (parts.size < 4) return null
        return parts[3].takeIf { it.isNotBlank() && it != "unknown" }
    }

    internal fun buildFileName(number: String?, timestampMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMillis))
        val safeDigits = number?.filter { it.isDigit() || it == '+' }?.take(20)?.takeIf { it.isNotEmpty() } ?: "unknown"
        return "call_${stamp}_${safeDigits}.m4a"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
