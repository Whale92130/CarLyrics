package com.carlyrics.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.util.Locale

/** Counts successful surface submissions. The car host may present fewer frames. */
internal class RenderStats {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val background = Paint().apply { color = 0xc0000000.toInt() }
    private var since = 0L
    private var count = 0
    private var total = 0L
    private var worst = 0L
    private var missed = 0L
    private var label = "Measuring FPS…"

    fun posted(start: Long, end: Long, pacer: FramePacer) {
        if (count == 0 && since == 0L) since = start
        count++
        total += end - start
        worst = maxOf(worst, end - start)
        missed += pacer.skipped
        if (end - since < 1000) return
        val runtime = Runtime.getRuntime()
        label = String.format(Locale.US, "%.1f/%d FPS   avg %.1f  max %d ms   missed %d   %d MiB",
            count * 1000.0 / (end - since), pacer.fps, total.toDouble() / count, worst, missed,
            (runtime.totalMemory() - runtime.freeMemory()) / 1048576)
        since = end
        count = 0
        total = 0
        worst = 0
        missed = 0
    }

    fun draw(canvas: Canvas, area: Rect, stage: String, position: Long?, offset: String) {
        val size = (area.width() / 36f).coerceIn(10f, 24f)
        ink.textSize = size
        val x = area.left + 4f
        val y = area.top + size
        canvas.drawRect(area.left.toFloat(), area.top.toFloat(), area.right.toFloat(), y + 1.6f * size, background)
        canvas.drawText(label, x, y, ink)
        val backend = if (canvas.isHardwareAccelerated) "GPU" else "CPU"
        canvas.drawText("$backend  $stage  ${position ?: "-"} ms   offset $offset", x, y + size * 1.2f, ink)
    }
}
