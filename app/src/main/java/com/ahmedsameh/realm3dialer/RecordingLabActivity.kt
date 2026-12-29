package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.CallAudioState
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recording Lab (v1.4.0): on-device diagnostic screen for the muffled
 * far-end audio question. Runs the Claude-spec profiles A–E, 20 s each,
 * one untouched WAV per profile, with the structured NidaaRec log shown
 * live and shareable as a report. Recording requires the explicit
 * "other party informed and agreed" checkbox and is always visible here.
 * WAV masters stay in the Lab folder only; production recordings never
 * come from this screen.
 */
class RecordingLabActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var consentCheck: CheckBox
    private lateinit var speakerCheck: CheckBox
    private lateinit var profileText: TextView
    private lateinit var statusText: TextView
    private lateinit var logText: TextView
    private lateinit var mainButton: Button
    private lateinit var stopButton: Button
    private lateinit var filesContainer: LinearLayout

    private var queueIndex: Int = 0
    private var recorder: AudioPcmRecorder? = null
    private var currentProfile: RecordingPlan.LabProfile? = null
    private var currentFile: File? = null
    private var recordingStartedAt: Long = 0L
    private var modeOverrideAppliedByLab: Boolean = false
    private var routeChangedByLab: Int? = null
    private var waitingRouteFor: RecordingPlan.LabProfile? = null
    private var routeDeadline: Long = 0L

    private val ticker = object : Runnable {
        override fun run() {
            updateProfileText()
            updateLog()
            if (recorder != null) {
                handler.postDelayed(this, 500L)
            }
        }
    }

    private val autoStop = Runnable {
        if (recorder != null) {
            stopRecording(advance = false)
            statusText.text = "انتهت 20 ثانية — اضغط «التالي» للانتقال للبروفايل التالي."
        }
    }

    private val routeWait = object : Runnable {
        override fun run() {
            val profile = waitingRouteFor ?: return
            val routed = CallSession.audioState?.route == CallAudioState.ROUTE_SPEAKER
            if (routed || SystemClock.elapsedRealtime() >= routeDeadline) {
                waitingRouteFor = null
                beginCapture(profile)
            } else {
                handler.postDelayed(this, 100L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallSession.bind(this)
        setContentView(buildContent())
        RecordingDiagnostics.log("LAB open " + RecordingDiagnostics.envLine(this))
        refreshFiles()
        updateProfileText()
        updateMainButton()
        updateLog()
    }

    override fun onPause() {
        super.onPause()
        waitingRouteFor = null
        handler.removeCallbacks(routeWait)
        if (recorder != null) stopRecording(advance = false)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (recorder != null) stopRecording(advance = false)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECORD_AUDIO) {
            statusText.text = if (CallRecorder.hasPermission(this)) {
                "تم منح صلاحية الميكروفون — اضغط «بدء» مجددًا."
            } else {
                "صلاحية الميكروفون مطلوبة لتشغيل مختبر التسجيل."
            }
            updateMainButton()
        }
    }

    private fun buildContent(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        column.addView(TextView(this).apply {
            text = "مختبر التسجيل Recording Lab"
            textSize = 20f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        })
        column.addView(bodyText(
            "خط الأساس أولًا بلا مكالمة: شغّل مقطع كلام من السماعة وسجّل A ثم B. " +
                "ثم في مكالمة (بموافقة الطرف الآخر): A ثم B ثم C مع مساعد الوصول مفعّلًا، " +
                "وبعد إطفائه D ثم E. كل بروفايل 20 ثانية وملف WAV منفصل. " +
                "أثناء B يمكن التقاط dumpsys media.audio_flinger وdumpsys media.audio_policy وdumpsys audio من ADB."
        ).apply { setPadding(0, dp(6), 0, 0) })

        consentCheck = CheckBox(this).apply {
            text = "الطرف الآخر مطّلع وموافق على التسجيل"
            textSize = 15f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            setOnCheckedChangeListener { _, _ -> updateMainButton() }
        }
        column.addView(consentCheck)

        speakerCheck = CheckBox(this).apply {
            text = "تشغيل المكبر أثناء الاختبار (أثناء مكالمة نشطة)"
            textSize = 14f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            isChecked = true
        }
        column.addView(speakerCheck)

        profileText = TextView(this).apply {
            textSize = 15f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
            setTextColor(color(R.color.accent))
            setPadding(0, dp(10), 0, 0)
        }
        column.addView(profileText)

        statusText = bodyText("").apply { setPadding(0, dp(2), 0, 0) }
        column.addView(statusText)

        mainButton = labButton("") {
            when {
                recorder != null -> stopRecording(advance = true)
                waitingRouteFor != null -> {
                    waitingRouteFor = null
                    handler.removeCallbacks(routeWait)
                    updateMainButton()
                }
                queueIndex < RecordingPlan.LAB_PROFILES.size -> {
                    startProfile(RecordingPlan.LAB_PROFILES[queueIndex])
                }
            }
        }
        column.addView(mainButton)

        stopButton = labButton("إيقاف التسجيل الحالي", subtle = true) {
            if (recorder != null) stopRecording(advance = false)
        }
        column.addView(stopButton)

        column.addView(labButton("مشاركة تقرير Lab (NidaaRec)", subtle = true) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "تقرير مختبر التسجيل")
                putExtra(Intent.EXTRA_TEXT, RecordingDiagnostics.shareText())
            }
            runCatching { startActivity(Intent.createChooser(intent, "مشاركة تقرير Lab")) }
                .onFailure { statusText.text = "تعذّرت مشاركة التقرير." }
        })

        column.addView(labButton("مسح سجل NidaaRec", subtle = true) {
            RecordingDiagnostics.clear()
            updateLog()
        })

        column.addView(TextView(this).apply {
            text = "سجل NidaaRec (مباشر)"
            textSize = 14f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            setPadding(0, dp(14), 0, dp(4))
        })
        logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setTextColor(color(R.color.on_surface))
            background = UiKit.rounded(this@RecordingLabActivity, color(R.color.surface_variant), 14f)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        column.addView(
            logText,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        column.addView(TextView(this).apply {
            text = "ملفات Lab (WAV)"
            textSize = 14f
            typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            setPadding(0, dp(14), 0, dp(4))
        })
        filesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        column.addView(filesContainer)

        return ScrollView(this).apply { addView(column) }
    }

    private fun startProfile(profile: RecordingPlan.LabProfile) {
        if (!consentCheck.isChecked) {
            statusText.text = "علّم أولًا على «الطرف الآخر مطّلع وموافق»."
            return
        }
        if (!CallRecorder.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
            statusText.text = "امنح صلاحية الميكروفون ثم اضغط «بدء» مجددًا."
            return
        }
        if (profile.requiresUnprocessedProperty && !RecordingDiagnostics.isUnprocessedSupported(this)) {
            RecordingDiagnostics.log("LAB skip profile=${profile.id} unprocessedProp=false")
            statusText.text = "Profile ${profile.id} تخطّي: الجهاز لا يدعم مصدر UNPROCESSED."
            queueIndex++
            updateProfileText()
            updateMainButton()
            updateLog()
            return
        }
        if (profile.accessibility == RecordingPlan.LabAccessibility.ON &&
            !RecorderAccessibilityService.isArmed(this)
        ) {
            RecordingDiagnostics.log(
                "LAB warn profile=${profile.id} accessibility-armed=false (Run 1 يفترض تفعيل مساعد التسجيل)"
            )
        }
        val manager = getSystemService(AudioManager::class.java)
        if (profile.releaseModeFirst) {
            runCatching { manager?.mode = AudioManager.MODE_NORMAL }
            modeOverrideAppliedByLab = false
            RecordingDiagnostics.log(
                "LAB profile=${profile.id} release MODE_NORMAL first readback=${manager?.mode}"
            )
        }
        if (profile.forceCommunicationMode) {
            runCatching { manager?.mode = AudioManager.MODE_IN_COMMUNICATION }
            modeOverrideAppliedByLab = true
        }
        RecordingDiagnostics.currentProfile = "lab-${profile.id}"
        RecordingDiagnostics.log(RecordingDiagnostics.envLine(this))

        if (speakerCheck.isChecked && CallSession.currentCall != null) {
            val route = CallSession.audioState?.route
            if (route != CallAudioState.ROUTE_SPEAKER) {
                if (routeChangedByLab == null) {
                    routeChangedByLab = route ?: CallAudioState.ROUTE_EARPIECE
                }
                CallSession.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
                waitingRouteFor = profile
                routeDeadline = SystemClock.elapsedRealtime() + 1500L
                statusText.text = "في انتظار تأكيد مسار المكبر…"
                updateMainButton()
                handler.post(routeWait)
                return
            }
        }
        beginCapture(profile)
    }

    private fun beginCapture(profile: RecordingPlan.LabProfile) {
        val dir = labDir().apply { if (!exists()) mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "lab_${profile.id}_$stamp.wav")
        val rec = AudioPcmRecorder(
            context = applicationContext,
            primarySource = profile.source,
            secondarySource = null,
            sampleRate = RecordingPlan.LAB_SAMPLE_RATE,
            enableAgc = false,
            disableCallEffects = true,
            targetFile = file,
            targetUri = null,
            targetDescriptor = null,
            profileLabel = "lab-${profile.id}"
        )
        if (!rec.start()) {
            statusText.text = "تعذّر فتح مصدر Profile ${profile.id} على هذا الجهاز."
            RecordingDiagnostics.log("LAB start FAILED profile=${profile.id}")
            releaseLabModeIfNeeded()
            restoreLabRouteIfNeeded()
            updateMainButton()
            updateLog()
            return
        }
        recorder = rec
        currentProfile = profile
        currentFile = file
        recordingStartedAt = SystemClock.elapsedRealtime()
        handler.postDelayed(autoStop, RecordingPlan.LAB_DURATION_MS)
        handler.post(ticker)
        updateProfileText()
        updateMainButton()
        updateLog()
    }

    private fun stopRecording(advance: Boolean) {
        val rec = recorder ?: return
        recorder = null
        handler.removeCallbacks(autoStop)
        handler.removeCallbacks(ticker)
        val profile = currentProfile
        val file = currentFile
        val wrote = rec.stop()
        releaseLabModeIfNeeded()
        val manager = getSystemService(AudioManager::class.java)
        val modeAfter = runCatching { manager?.mode ?: -1 }.getOrDefault(-1)
        RecordingDiagnostics.log(RecordingDiagnostics.stopLine(modeAfter))
        restoreLabRouteIfNeeded()
        RecordingDiagnostics.log(
            "LAB stop profile=${profile?.id} file=${file?.name} bytes=${file?.length() ?: 0L} wrote=$wrote"
        )
        currentProfile = null
        currentFile = null
        if (advance) queueIndex++
        statusText.text = when {
            file == null -> "توقف التسجيل."
            wrote -> "حُفظ ${file.name} (${CallRecorder.formatFileSize(file.length())})."
            else -> "لم يُكتب صوت فعلي في هذا البروفايل."
        }
        refreshFiles()
        updateProfileText()
        updateMainButton()
        updateLog()
    }

    private fun releaseLabModeIfNeeded() {
        if (!modeOverrideAppliedByLab) return
        modeOverrideAppliedByLab = false
        val manager = getSystemService(AudioManager::class.java)
        runCatching { manager?.mode = AudioManager.MODE_NORMAL }
    }

    private fun restoreLabRouteIfNeeded() {
        val previous = routeChangedByLab ?: return
        routeChangedByLab = null
        CallSession.setAudioRoute(previous)
    }

    private fun labDir(): File = File(CallRecorder.recordingsDir(this), "Lab")

    private fun refreshFiles() {
        if (!::filesContainer.isInitialized) return
        filesContainer.removeAllViews()
        val files = labDir().listFiles { f ->
            f.isFile && f.name.endsWith(".wav", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            filesContainer.addView(bodyText("لا ملفات Lab بعد."))
            return
        }
        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(
                bodyText("${file.name} • ${CallRecorder.formatFileSize(file.length())}"),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val play = Button(this).apply {
                text = "تشغيل"
                isAllCaps = false
                setOnClickListener {
                    runCatching {
                        val uri = FileProvider.getUriForFile(
                            this@RecordingLabActivity, "$packageName.fileprovider", file
                        )
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "audio/wav")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "تشغيل تسجيل Lab"))
                    }.onFailure { statusText.text = "تعذّر تشغيل الملف." }
                }
            }
            row.addView(play)
            val share = Button(this).apply {
                text = "مشاركة"
                isAllCaps = false
                setOnClickListener {
                    runCatching {
                        val uri = FileProvider.getUriForFile(
                            this@RecordingLabActivity, "$packageName.fileprovider", file
                        )
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "audio/wav"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = android.content.ClipData.newRawUri(file.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "مشاركة تسجيل Lab"))
                    }.onFailure { statusText.text = "تعذّرت مشاركة الملف." }
                }
            }
            row.addView(share)
            filesContainer.addView(row)
        }
    }

    private fun updateProfileText() {
        if (!::profileText.isInitialized) return
        val recording = currentProfile
        profileText.text = when {
            recording != null -> {
                val elapsed = (SystemClock.elapsedRealtime() - recordingStartedAt) / 1000L
                "يسجّل Profile ${recording.id} (${recording.description}) — $elapsed / 20 ث"
            }
            queueIndex < RecordingPlan.LAB_PROFILES.size -> {
                val next = RecordingPlan.LAB_PROFILES[queueIndex]
                "التالي: Profile ${next.id} — ${next.description} " +
                    "(${queueIndex + 1} من ${RecordingPlan.LAB_PROFILES.size})"
            }
            else -> "انتهت جولات Lab الخمس."
        }
    }

    private fun updateMainButton() {
        if (!::mainButton.isInitialized) return
        val recording = recorder != null
        mainButton.isEnabled = when {
            recording -> true
            waitingRouteFor != null -> true
            queueIndex < RecordingPlan.LAB_PROFILES.size -> consentCheck.isChecked
            else -> false
        }
        stopButton.isEnabled = recording
        mainButton.text = when {
            recording -> "إيقاف والانتقال للبروفايل التالي ▸"
            waitingRouteFor != null -> "إلغاء الانتظار"
            queueIndex < RecordingPlan.LAB_PROFILES.size -> {
                val next = RecordingPlan.LAB_PROFILES[queueIndex]
                if (!consentCheck.isChecked) {
                    "بدء Profile ${next.id} (علّم الموافقة أولًا)"
                } else {
                    "بدء Profile ${next.id}"
                }
            }
            else -> "انتهت الجولات"
        }
    }

    private fun updateLog() {
        if (!::logText.isInitialized) return
        val lines = RecordingDiagnostics.tail(80)
        logText.text = if (lines.isEmpty()) {
            "لا سجلات بعد."
        } else {
            lines.joinToString("\n")
        }
    }

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        typeface = UiKit.arabic(this@RecordingLabActivity, bold = false)
        setTextColor(color(R.color.on_surface))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun labButton(
        label: String,
        primary: Boolean = false,
        subtle: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        typeface = UiKit.arabic(this@RecordingLabActivity, bold = true)
        val bg = when {
            primary -> color(R.color.accent)
            subtle -> color(R.color.surface_variant)
            else -> color(R.color.accent_container)
        }
        val fg = when {
            primary -> color(R.color.on_call_action)
            subtle -> color(R.color.on_surface_variant)
            else -> color(R.color.accent)
        }
        background = UiKit.rippleRect(this@RecordingLabActivity, bg, 18f, color(R.color.accent_ripple))
        setTextColor(fg)
        contentDescription = label
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(8) }
    }

    private fun dp(value: Int): Int = UiKit.dp(this, value)
    private fun color(resId: Int): Int =
        UiKit.resolveColor(this, resId, DialPrefs(this).accentTheme)

    private companion object {
        const val REQUEST_RECORD_AUDIO = 4301
    }
}
