package com.chris.screentranslate

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Draws the "working…" pill and the full-screen translated page on top of other apps. */
class OverlayController(private val service: AccessibilityService) {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val ctx: Context = ContextThemeWrapper(service, R.style.Theme_ScreenTranslate)
    private val handler = Handler(Looper.getMainLooper())
    private val density = service.resources.displayMetrics.density

    private var statusView: TextView? = null
    private var resultView: View? = null

    val isShowing: Boolean get() = statusView != null || resultView != null
    val isResultShowing: Boolean get() = resultView != null

    // ---- Status pill ("Reading text…", "Downloading language pack…", errors) ----------

    fun showStatus(text: String, autoHideMs: Long = 0) {
        handler.removeCallbacksAndMessages(null)
        val view = statusView ?: (LayoutInflater.from(ctx).inflate(R.layout.overlay_status, null) as TextView).also {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (56 * density).toInt()
            }
            wm.addView(it, lp)
            statusView = it
        }
        view.text = text
        if (autoHideMs > 0) handler.postDelayed({ hideStatus() }, autoHideMs)
    }

    private fun hideStatus() {
        statusView?.let { runCatching { wm.removeView(it) } }
        statusView = null
    }

    // ---- Full-screen translated page ---------------------------------------------------

    fun showResult(screenshot: Bitmap, result: TranslationResult) {
        handler.removeCallbacksAndMessages(null)
        hideStatus()
        hideResult()

        val root = LayoutInflater.from(ctx).inflate(R.layout.overlay_result, null) as OverlayRoot
        val page = root.findViewById<TranslationView>(R.id.translationView)
        val chip = root.findViewById<TextView>(R.id.indicatorChip)
        val panel = root.findViewById<LinearLayout>(R.id.bottomPanel)
        val detail = root.findViewById<TextView>(R.id.detailText)
        val summary = root.findViewById<TextView>(R.id.summaryText)
        val btnOriginal = root.findViewById<TextView>(R.id.btnOriginal)
        val btnCopy = root.findViewById<TextView>(R.id.btnCopy)
        val btnClose = root.findViewById<TextView>(R.id.btnClose)

        val from = Langs.displayName(result.sourceLang)
        val to = Langs.displayName(result.targetLang)

        page.setContent(screenshot, result.blocks)

        fun refreshLabels() {
            if (page.showOriginal) {
                chip.text = "Showing original ($from) · tap for $to"
                btnOriginal.text = "Translated"
            } else {
                chip.text = "Translated from $from → $to"
                btnOriginal.text = "Original"
            }
        }
        refreshLabels()
        summary.text = "${result.translatedCount} items · tap any text for details"

        val toggle = View.OnClickListener {
            page.showOriginal = !page.showOriginal
            refreshLabels()
        }
        chip.setOnClickListener(toggle)
        btnOriginal.setOnClickListener(toggle)

        btnCopy.setOnClickListener {
            val text = result.blocks.joinToString("\n") { it.translated ?: it.original }
            service.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Translation", text))
            Toast.makeText(service, "Translation copied", Toast.LENGTH_SHORT).show()
        }
        btnClose.setOnClickListener { dismiss() }
        root.onBack = { dismiss() }

        page.onBlockTapped = { block ->
            if (block == null) {
                detail.visibility = View.GONE
            } else {
                detail.visibility = View.VISIBLE
                detail.text = buildString {
                    append(from).append(":\n").append(block.original)
                    append("\n\n").append(to).append(":\n")
                    append(block.translated ?: "(left as is)")
                }
            }
        }

        // Keep the chip below the status bar and the panel above the navigation bar.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            (chip.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + (8 * density).toInt()
            (panel.layoutParams as FrameLayout.LayoutParams).bottomMargin = bars.bottom + (12 * density).toInt()
            chip.requestLayout()
            panel.requestLayout()
            insets
        }

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        wm.addView(root, lp)
        root.isFocusableInTouchMode = true
        root.requestFocus()
        resultView = root
    }

    private fun hideResult() {
        resultView?.let { runCatching { wm.removeView(it) } }
        resultView = null
    }

    fun dismiss() {
        handler.removeCallbacksAndMessages(null)
        hideStatus()
        hideResult()
    }
}
