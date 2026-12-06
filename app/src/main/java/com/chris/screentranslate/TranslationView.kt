package com.chris.screentranslate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Shows the captured page exactly where it was, with each piece of foreign text painted
 * over by its translation on a patch of the original background colour (Google Lens style).
 */
class TranslationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private class Item(
        val block: TranslatedBlock,
        val rect: RectF,
        val background: Int,
        val layout: StaticLayout?,
        val textLeft: Float,
        val textTop: Float
    )

    var showOriginal = false
        set(value) { field = value; invalidate() }

    var onBlockTapped: ((TranslatedBlock?) -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var items: List<Item> = emptyList()
    private var selected: Item? = null

    private val density = resources.displayMetrics.density
    private val pad = 3 * density
    private val corner = 4 * density
    private val minTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, resources.displayMetrics)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val screenPos = IntArray(2)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = 0xFF1A73E8.toInt()
    }

    fun setContent(screenshot: Bitmap, blocks: List<TranslatedBlock>) {
        bitmap = screenshot
        items = blocks.map { prepare(screenshot, it) }
        selected = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        canvas.drawColor(Color.BLACK)
        // The screenshot is in screen pixels; line it up with wherever this window sits.
        getLocationOnScreen(screenPos)
        canvas.save()
        canvas.translate(-screenPos[0].toFloat(), -screenPos[1].toFloat())
        canvas.drawBitmap(bmp, 0f, 0f, null)

        if (!showOriginal) {
            for (item in items) {
                val layout = item.layout ?: continue
                fillPaint.color = item.background
                canvas.drawRoundRect(item.rect, corner, corner, fillPaint)
                canvas.save()
                canvas.translate(item.textLeft, item.textTop)
                layout.draw(canvas)
                canvas.restore()
            }
        }
        selected?.let { canvas.drawRoundRect(it.rect, corner, corner, highlightPaint) }
        canvas.restore()
    }

    // ---- Tapping a piece of text shows original + translation in the panel -------------

    private var downX = 0f
    private var downY = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (abs(event.x - downX) < touchSlop && abs(event.y - downY) < touchSlop) {
                    getLocationOnScreen(screenPos)
                    val sx = event.x + screenPos[0]
                    val sy = event.y + screenPos[1]
                    val hit = items.lastOrNull { it.rect.contains(sx, sy) }
                    selected = if (hit == selected) null else hit
                    invalidate()
                    onBlockTapped?.invoke(selected?.block)
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    // ---- Layout of each translated block -----------------------------------------------

    private fun prepare(bmp: Bitmap, block: TranslatedBlock): Item {
        val rect = RectF(block.box).apply { inset(-pad, -pad) }
        val background = sampleBackground(bmp, block.box)
        val text = block.translated
            ?: return Item(block, rect, background, null, rect.left, rect.top)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (Color.luminance(background) > 0.5f) 0xFF111111.toInt() else Color.WHITE
        }
        val lineHeight = block.box.height().toFloat() / block.lineCount
        var size = max(minTextPx, lineHeight * 0.72f)
        paint.textSize = size

        // A short label usually gets longer in English: let it widen a little rather
        // than shrinking the text to nothing.
        if (block.lineCount == 1) {
            val needed = paint.measureText(text) + pad * 2
            if (needed > rect.width()) {
                val newWidth = min(needed, max(rect.width() * 1.8f, rect.width() + 48 * density))
                    .coerceAtMost(bmp.width.toFloat())
                val left = (rect.centerX() - newWidth / 2).coerceIn(0f, bmp.width - newWidth)
                rect.left = left
                rect.right = left + newWidth
            }
        }

        val align = if (block.lineCount == 1) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
        val innerWidth = (rect.width() - pad * 2).toInt().coerceAtLeast(1)
        var layout = buildLayout(text, paint, innerWidth, align)
        while (layout.height > rect.height() - pad && size > minTextPx) {
            size = max(minTextPx, size * 0.9f)
            paint.textSize = size
            layout = buildLayout(text, paint, innerWidth, align)
        }
        // Still too tall at the smallest size: let the patch grow downwards.
        if (layout.height > rect.height() - pad) rect.bottom = rect.top + layout.height + pad * 2

        val top = rect.top + (rect.height() - layout.height) / 2f
        return Item(block, rect, background, layout, rect.left + pad, top)
    }

    private fun buildLayout(text: String, paint: TextPaint, width: Int, align: Layout.Alignment) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(align)
            .setIncludePad(false)
            .build()

    /** Most common colour just around the text: a good guess at its background. */
    private fun sampleBackground(bmp: Bitmap, box: Rect): Int {
        val w = bmp.width
        val h = bmp.height
        val l = (box.left - 2).coerceIn(0, w - 1)
        val r = (box.right + 1).coerceIn(0, w - 1)
        val t = (box.top - 2).coerceIn(0, h - 1)
        val b = (box.bottom + 1).coerceIn(0, h - 1)

        // bucket (4 bits per channel) -> [count, rSum, gSum, bSum]
        val buckets = HashMap<Int, IntArray>()
        fun add(x: Int, y: Int) {
            val c = bmp.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
            val red = Color.red(c); val green = Color.green(c); val blue = Color.blue(c)
            val key = ((red shr 4) shl 8) or ((green shr 4) shl 4) or (blue shr 4)
            val acc = buckets.getOrPut(key) { IntArray(4) }
            acc[0]++; acc[1] += red; acc[2] += green; acc[3] += blue
        }
        for (i in 0..20) {
            val x = l + (r - l) * i / 20
            add(x, t); add(x, b)
        }
        for (i in 0..10) {
            val y = t + (b - t) * i / 10
            add(l, y); add(r, y)
        }
        val best = buckets.values.maxByOrNull { it[0] } ?: return Color.WHITE
        return Color.rgb(best[1] / best[0], best[2] / best[0], best[3] / best[0])
    }
}
