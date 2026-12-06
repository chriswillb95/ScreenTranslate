package com.chris.screentranslate

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Does the actual work when the tile is tapped: closes the pull-down panel, takes a
 * screenshot of whatever app is underneath, translates it and shows the overlay.
 * Being an accessibility service means no "start recording?" prompt every time.
 */
class TranslateAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TranslateAccessibilityService? = null
            private set

        /** Time for the Quick Settings panel to finish sliding away before the screenshot. */
        private const val SHADE_CLOSE_DELAY_MS = 750L
    }

    private val scope = MainScope()
    private var job: Job? = null
    private lateinit var overlay: OverlayController
    private var resultShownAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = OverlayController(this)
        TileService.requestListeningState(this, ComponentName(this, TranslateTileService::class.java))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Close the translation if the user leaves the app (home, recents, switching apps).
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!::overlay.isInitialized || !overlay.isResultShowing) return
        if (SystemClock.uptimeMillis() - resultShownAt < 1500) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return
        overlay.dismiss()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        instance = null
        job?.cancel()
        if (::overlay.isInitialized) overlay.dismiss()
        scope.cancel()
    }

    /** Called by the Quick Settings tile. Tapping again while busy/showing closes it. */
    fun onTileTapped() {
        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)

        if (job?.isActive == true) {
            job?.cancel()
            overlay.dismiss()
            return
        }
        if (overlay.isShowing) {
            overlay.dismiss()
            return
        }

        job = scope.launch {
            try {
                delay(SHADE_CLOSE_DELAY_MS)
                val shot = captureScreen()
                overlay.showStatus("Reading text…")
                val result = ScreenTranslator(this@TranslateAccessibilityService)
                    .translate(shot) { overlay.showStatus(it) }
                overlay.showResult(shot, result)
                resultShownAt = SystemClock.uptimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NothingToTranslateException) {
                overlay.showStatus(e.message ?: "Nothing to translate", autoHideMs = 3000)
            } catch (e: Exception) {
                overlay.showStatus("Couldn't translate: ${e.message ?: e.javaClass.simpleName}", autoHideMs = 4000)
            }
        }
    }

    private suspend fun captureScreen(): Bitmap {
        return try {
            takeScreenshotOnce()
        } catch (e: ScreenshotException) {
            // Android only allows one accessibility screenshot per second: wait and retry once.
            if (e.code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                delay(1100)
                takeScreenshotOnce()
            } else throw e
        }
    }

    private class ScreenshotException(val code: Int, message: String) : Exception(message)

    private suspend fun takeScreenshotOnce(): Bitmap = suspendCancellableCoroutine { cont ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer = result.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                // Software copy so we can read pixel colours and hand it to ML Kit.
                val bitmap = hw?.copy(Bitmap.Config.ARGB_8888, false)
                hw?.recycle()
                buffer.close()
                if (bitmap != null) cont.resume(bitmap)
                else cont.resumeWithException(IllegalStateException("couldn't read the screenshot"))
            }

            override fun onFailure(errorCode: Int) {
                val msg = when (errorCode) {
                    ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "screen access isn't allowed"
                    ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "too soon after the last one"
                    ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "this app blocks screenshots"
                    else -> "screenshot failed (code $errorCode)"
                }
                cont.resumeWithException(ScreenshotException(errorCode, msg))
            }
        })
    }
}
