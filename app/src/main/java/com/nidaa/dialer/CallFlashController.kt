package com.nidaa.dialer

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread

/**
 * Camera torch strobe alert for incoming ringing calls.
 *
 * Uses [CameraManager.setTorchMode] (no CAMERA runtime permission required on API 23+).
 * Runs strictly on a background daemon HandlerThread and always forces torch OFF
 * on stop, answer, reject, silence, disconnect, or service detach.
 */
object CallFlashController {

    private val lock = Any()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var active = false
    private var torchOn = false
    private var cachedCameraId: String? = null
    private var cameraIdLookedUp = false
    private var stepIndex = 0
    private var remainingPulses = -1 // -1 = repeat while ringing

    // Double-pulse pattern (on, off, on, off pause) matching classic Android flash alerts
    private val patternMs = longArrayOf(150L, 110L, 150L, 580L)

    @Volatile
    private var activeContext: Context? = null

    private val stepRunnable = object : Runnable {
        override fun run() {
            val ctx: Context
            val nextOn: Boolean
            val delay: Long
            val finishNow: Boolean
            synchronized(lock) {
                if (!active) return
                ctx = activeContext ?: return
                val isOnPhase = (stepIndex % 2) == 0
                nextOn = isOnPhase
                delay = patternMs[stepIndex % patternMs.size]
                stepIndex = (stepIndex + 1) % patternMs.size
                if (!isOnPhase && remainingPulses > 0) {
                    remainingPulses--
                    if (remainingPulses == 0) {
                        active = false
                        finishNow = true
                    } else {
                        finishNow = false
                    }
                } else {
                    finishNow = false
                }
            }
            if (finishNow) {
                setTorchLocked(ctx, false)
                return
            }
            setTorchLocked(ctx, nextOn)
            synchronized(lock) {
                if (active) {
                    handler?.postDelayed(this, delay)
                }
            }
        }
    }

    /** Pure policy helper for unit tests. */
    fun shouldFlash(flashEnabled: Boolean, quietIncoming: Boolean): Boolean =
        flashEnabled && !quietIncoming

    fun hasFlash(context: Context): Boolean = findBackFlashCameraId(context) != null

    fun startIfAllowed(context: Context) {
        val appCtx = context.applicationContext
        val prefs = DialPrefs(appCtx)
        if (!shouldFlash(prefs.flashOnIncomingCall, prefs.quietIncomingMode)) return
        if (findBackFlashCameraId(appCtx) == null) return
        synchronized(lock) {
            ensureThreadLocked()
            activeContext = appCtx
            active = true
            remainingPulses = -1
            stepIndex = 0
            handler?.removeCallbacks(stepRunnable)
            handler?.post(stepRunnable)
        }
    }

    /** Runs a brief 2-blink test pulse so the user can verify flash alert works. */
    fun testFlash(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (findBackFlashCameraId(appCtx) == null) return false
        synchronized(lock) {
            ensureThreadLocked()
            activeContext = appCtx
            active = true
            remainingPulses = 2 // 2 full double-blink phases (4 flashes? Actually 2 on/off pulses)
            stepIndex = 0
            handler?.removeCallbacks(stepRunnable)
            handler?.post(stepRunnable)
        }
        return true
    }

    fun stop() {
        val ctx: Context?
        val wasTorchOn: Boolean
        synchronized(lock) {
            active = false
            remainingPulses = -1
            handler?.removeCallbacks(stepRunnable)
            ctx = activeContext
            wasTorchOn = torchOn
        }
        if (ctx != null && wasTorchOn) {
            setTorchLocked(ctx, false)
        }
    }

    private fun ensureThreadLocked() {
        if (thread == null || thread?.isAlive != true) {
            val t = HandlerThread("call_flash_controller").apply {
                isDaemon = true
                start()
            }
            thread = t
            handler = Handler(t.looper)
        }
    }

    private fun findBackFlashCameraId(context: Context): String? {
        synchronized(lock) {
            if (cameraIdLookedUp) return cachedCameraId
            val cm = context.getSystemService(CameraManager::class.java) ?: return null
            val found = runCatching {
                val ids = cm.cameraIdList
                val backWithFlash = ids.firstOrNull { id ->
                    val chars = cm.getCameraCharacteristics(id)
                    chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                        chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
                backWithFlash ?: ids.firstOrNull { id ->
                    cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()
            cachedCameraId = found
            cameraIdLookedUp = true
            return found
        }
    }

    private fun setTorchLocked(context: Context, enabled: Boolean) {
        val camId = findBackFlashCameraId(context) ?: return
        val cm = context.getSystemService(CameraManager::class.java) ?: return
        runCatching {
            cm.setTorchMode(camId, enabled)
            synchronized(lock) { torchOn = enabled }
        }.onFailure {
            synchronized(lock) {
                torchOn = false
                if (enabled) active = false
            }
        }
    }
}
