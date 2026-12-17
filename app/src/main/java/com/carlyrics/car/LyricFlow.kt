package com.carlyrics.car

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import com.carlyrics.car.SongScore.Line
import com.carlyrics.car.SongScore.Word
import kotlin.math.abs
import kotlin.math.min

/** A continuous lyric sheet. All positions and colors are functions of media time. */
internal class LyricFlow(assets: AssetManager, val score: SongScore) {
    companion object {
        const val PAPER = 0xff080911.toInt()
        private const val UNSUNG = 0xffb8c3dd.toInt()
        private const val SCENE_HEIGHT = 510f
        private const val PITCH = 163f
        private const val EDGE = .03f
        private const val LEAD = 530
        private const val TURN = 760
    }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.createFromAsset(assets, "fonts/Manrope-ExtraBold.ttf")
        textSize = 90f
    }
    private val spark = score.song.spark?.let { SparkEffect(it) }
    private val neutral = score.song.palette.getValue("WHITE")
    val breaks = SongBreaks(score, ink.typeface)
    // Draw in fractions of the viewport. Only the outer 3% feathers to the background.
    private fun edgeMask(color: Int) = Paint().apply {
        shader = LinearGradient(-.5f, 0f, -.5f + EDGE, 0f, color, color and 0xffffff, Shader.TileMode.CLAMP)
    }
    private val mask = edgeMask(PAPER)
    private val dropMask = spark?.let { edgeMask(it.colors.fill) } ?: mask
    private val shift = Matrix()
    private val brushes = mutableMapOf<Int, LinearGradient>()

    private data class Token(val word: Word, val left: Float, val stops: FloatArray) {
        private var at = Int.MIN_VALUE
        private var cursor = 0f
        fun cursorAt(time: Int): Float {
            if (at != time) {
                cursor = word.cursor(time)
                at = time
            }
            return cursor
        }
    }
    private data class Row(
        val line: Line, val tokens: List<Token>, val width: Float, val baseline: Float,
        val pan: IntRange?, val minWindow: Float
    )

    private val rows = score.lines.map { line ->
        var x = 0f
        val space = ink.measureText(" ")
        val tokens = line.words.map { word ->
            val widths = FloatArray(word.text.length)
            ink.getTextWidths(word.text, widths)
            val stops = FloatArray(widths.size + 1)
            for (i in widths.indices) stops[i + 1] = stops[i] + widths[i]
            val token = Token(word, x, stops)
            x += stops.last() + space
            token
        }
        val width = x - space
        val label = line.words.joinToString(" ") { it.text }
        val bounds = Rect()
        ink.getTextBounds(label, 0, label.length, bounds)
        val pan = line.pan?.let {
            maxOf(it.first, line.words.first().end)..minOf(it.last, line.words.last().start)
        }?.takeIf { it.last > it.first }
        Row(line, tokens, width, -bounds.exactCenterY(), pan, minWindow(tokens, width, pan))
    }

    // A single smooth pan must keep every sung word inside the clear part of the screen.
    // At each onset the right edge must fit, and at each release the left edge must fit.
    private fun minWindow(tokens: List<Token>, width: Float, pan: IntRange?): Float {
        if (pan == null) return width
        val duration = pan.last - pan.first
        var travel = width
        for (token in tokens) {
            val onset = ease(token.word.start, pan.first, duration)
            val release = ease(token.word.end, pan.first, duration)
            val right = token.left + token.stops.last()
            if (onset < 1f) travel = min(travel, (width - right) / (1f - onset))
            if (release > 0f) travel = min(travel, token.left / release)
        }
        // Show at least eight ems of context at the largest scrolling size.
        return maxOf(ink.textSize * 8.2f, width - travel.coerceAtLeast(0f))
    }

    private fun ease(time: Int, start: Int, duration: Int): Float {
        val u = ((time - start).toFloat() / duration).coerceIn(0f, 1f)
        return u * u * (3 - 2 * u)
    }

    // The wipe uses the whole screen. Only lyric layout reserves room for the player.
    inline fun draw(
        canvas: Canvas, area: Rect, ms: Long, lyricsArea: Rect = area,
        drawPlayer: (onBrightDrop: Boolean) -> Unit = {}
    ) {
        if (area.isEmpty) return
        val saved = canvas.save()
        canvas.clipRect(area)
        val time = ms.toInt()
        if (spark == null) {
            drawPanel(canvas, lyricsArea, time, null)
            drawPlayer(false)
        } else {
            spark.draw(canvas, time, area) { drop ->
                drawPanel(canvas, lyricsArea, time, drop)
                drawPlayer(drop != null)
            }
        }
        canvas.restoreToCount(saved)
    }

    private fun drawPanel(canvas: Canvas, area: Rect, time: Int, drop: Spark?) = with(canvas) {
        if (area.isEmpty) return@with
        val saved = save()
        clipRect(area)
        translate(area.exactCenterX(), area.exactCenterY())
        val unit = area.height() / SCENE_HEIGHT
        val width = area.width() / unit
        scale(unit, unit)
        drawSheet(time, width, width * (1f - 2f * EDGE), drop)
        restoreToCount(saved)
    }

    // Most frames stay on the same row. A seek (including backwards) uses an upper bound.
    private var current = 0
    private fun rowIndex(time: Int): Int {
        val cue = time + LEAD
        if ((current == 0 || rows[current].line.start <= cue) &&
            (current == rows.lastIndex || rows[current + 1].line.start > cue)) return current
        var low = 0
        var high = rows.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (rows[mid].line.start <= cue) low = mid + 1 else high = mid
        }
        current = (low - 1).coerceAtLeast(0)
        return current
    }

    fun stage(ms: Long): String = when {
        score.song.spark?.windows?.any { ms.toInt() in it } == true -> "Spark"
        breaks.gaps.any { ms >= it.start && ms < it.end } -> "Wave"
        ms < rows.first().line.start -> "Title"
        else -> "Lyrics"
    }

    // Allow 200 ms of lead for the next fade or Spark even at double playback speed.
    fun isStationary(ms: Long): Boolean {
        if (!breaks.stillTitle(ms)) {
            val index = rowIndex(ms.toInt())
            val gap = breaks.afterLine[index]
            if (gap.hasSpectrum || gap.outro || ms < gap.start + 800 || ms >= gap.end - 5300) return false
            // A previous row can still be fading behind the current one.
            if (index > 0 && ms < rows[index - 1].line.end + 5100) return false
        }
        return score.song.spark?.windows?.none { ms + 200 >= it.first && ms <= it.last } != false
    }

    private fun Canvas.drawSheet(time: Int, width: Float, available: Float, drop: Spark?) {
        val next = rowIndex(time)
        val row = rows[next].line
        val standalone = beginsSection(next)
        val arrive = ease(time, row.start - LEAD, TURN)
        val closesSection = breaks.afterLine[next].hasSpectrum
        val enter = if (standalone) ease(time, row.start - SongBreaks.ENTER, SongBreaks.ENTER) else 1f
        val leave = if (closesSection) ease(time, row.end, SongBreaks.EXIT) else 0f
        val section = enter * (1 - leave)
        val sheet = save()
        translate(0f, 21 * (1 - enter) - 103 * leave)
        val center = if (standalone) next.toFloat() else next - 1 + arrive
        for (index in maxOf(0, next - 2)..minOf(rows.lastIndex, next + 1)) {
            if (index > next && beginsSection(index)) continue
            if (index < next && (standalone || beginsSection(index + 1))) continue
            val distance = index - center
            if (abs(distance) >= 1.25f) continue
            val line = rows[index].line
            val approach = ease(time, line.start - 5100, 1300)
            // Keep the sung line in place through a short pause, then let it scroll away.
            val releaseAt = maxOf(line.end + 3750, breaks.afterLine[index].end)
            val release = 1 - ease(time, releaseAt, 1350)
            val opacity = approach * release * section
            if (opacity > 0) drawRow(rows[index], distance, time, opacity, available, drop)
        }
        restoreToCount(sheet)
        val edgePaint = if (drop != null) dropMask else mask
        val edges = save()
        scale(width, 1f)
        drawRect(-.5f, -255f, -.5f + EDGE, 255f, edgePaint)
        scale(-1f, 1f)
        drawRect(-.5f, -255f, -.5f + EDGE, 255f, edgePaint)
        restoreToCount(edges)
        breaks.draw(this, time, width, drop)
    }

    private fun beginsSection(index: Int) =
        index == 0 || breaks.afterLine[index - 1].hasSpectrum

    private fun Canvas.drawRow(row: Row, distance: Float, time: Int, opacity: Float, available: Float, drop: Spark?) {
        val inverted = drop != null
        val focus = (1f - abs(distance)).coerceIn(0f, 1f)
        val visible = opacity * ((1.25f - abs(distance)) / .25f).coerceIn(0f, 1f)
        val base = visible * (if (inverted) .43f + .23f * focus else .31f + .34f * focus)
        val sung = visible * (if (inverted) .50f + .50f * focus else .29f + .71f * focus)
        // Fit the whole preview and grow it into place as it becomes the active line.
        // Glyphs scale uniformly. A line that already fits needs no horizontal travel.
        val preview = min(1.16f, available / row.width)
        val active = min(if (row.pan == null) 1.96f else 1.88f, available / row.minWindow)
        val size = preview + (active - preview) * focus
        val width = row.width * size
        val pan = row.pan
        val travel = (width - available).coerceAtLeast(0f)
        val offset = if (pan == null) 0f else travel * (.5f - ease(time, pan.first, pan.last - pan.first))
        val layer = save()
        translate(offset - width / 2f, distance * PITCH + row.baseline * size)
        scale(size, size)
        for (index in row.tokens.indices) {
            val token = row.tokens[index]
            val word = token.word
            val color = when {
                drop == null -> word.color
                word.color == neutral -> android.graphics.Color.BLACK
                else -> drop.emphasis
            }
            val cursor = token.cursorAt(time)
            if (cursor < word.text.length) {
                ink.color = drop?.emphasis ?: UNSUNG
                ink.alpha = (255 * base).toInt()
                drawText(word.text, token.left, 0f, ink)
            }
            if (cursor == 0f) continue

            // Paint the entire shaped word through a feathered color boundary.
            // Glyph positions, weight and spacing never change as the note advances.
            if (cursor < word.text.length) {
                val i = cursor.toInt()
                val stops = token.stops
                val position = stops[i] + (stops[i + 1] - stops[i]) * (cursor - i)
                val brush = brushes.getOrPut(color) {
                    LinearGradient(-10f, 0f, 10f, 0f, color, color and 0xffffff, Shader.TileMode.CLAMP)
                }
                shift.setTranslate(token.left + position, 0f)
                brush.setLocalMatrix(shift)
                ink.shader = brush
            }
            ink.color = color
            val age = time - word.end
            val rest = if (inverted) 1f else 1 - .22f * ease(age, 120, 520) * focus
            ink.alpha = (255 * sung * rest).toInt()
            drawText(word.text, token.left, 0f, ink)
            ink.shader = null
        }
        restoreToCount(layer)
    }
}
