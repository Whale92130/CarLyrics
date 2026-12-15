package com.carlyrics.car

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import com.carlyrics.car.TitaniumScore.Line
import com.carlyrics.car.TitaniumScore.Word
import com.carlyrics.media.TrackInfo
import kotlin.math.abs
import kotlin.math.min

/** A continuous lyric sheet. All positions and colors are functions of media time. */
internal class TitaniumFlow(assets: AssetManager) {
    companion object {
        const val START = 0L
        const val END = 245_134L
        const val PAPER = 0xff080911.toInt()
        private const val UNSUNG = 0xffb8c3dd.toInt()
        private const val SCENE_HEIGHT = 510f
        private const val PITCH = 163f
        private const val EDGE = .03f
        private const val LEAD = 530
        private const val TURN = 760

        // Only the album version has a score. Accept common player credit formats.
        private val title = Regex(
            """titanium(?:[\s(–—\[-]+(?:feat(?:uring)?|ft|with)\.?\s+sia[)\]]?)?(?:[\s•·|/-]+\(?lossless\)?)?""",
            RegexOption.IGNORE_CASE
        )
        private val artist = Regex("""\bdavid\s+guetta\b""", RegexOption.IGNORE_CASE)

        fun matches(track: TrackInfo): Boolean =
            (track.durationMillis ?: 0L) in 243_000L..247_000L &&
                title.matches(track.title.trim()) && artist.containsMatchIn(track.artist.orEmpty())

        fun positionFor(track: TrackInfo?, now: Long): Long? {
            if (track == null || !matches(track)) return null
            val position = if (track.isPlaying) track.estimatedPositionMillis(now)
                else track.playbackPositionMillis
            return position?.takeIf { it in START until minOf(END, track.durationMillis ?: END) }
        }
    }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.createFromAsset(assets, "fonts/Manrope-ExtraBold.ttf")
        textSize = 90f
    }
    private val breaks = TitaniumBreaks(assets, ink.typeface)
    // Draw in fractions of the viewport. Only the outer 3% feathers to the background.
    private val mask = Paint().apply {
        shader = LinearGradient(-.5f, 0f, -.5f + EDGE, 0f, PAPER, PAPER and 0xffffff, Shader.TileMode.CLAMP)
    }
    private val shift = Matrix()
    private val brushes = mutableMapOf<Int, LinearGradient>()

    private data class Token(val word: Word, val left: Float, val stops: FloatArray)
    private data class Row(
        val line: Line, val tokens: List<Token>, val width: Float, val baseline: Float,
        val pan: IntRange?, val minWindow: Float
    )

    private val rows = TitaniumScore.lines.map { line ->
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

    fun draw(canvas: Canvas, area: Rect, ms: Long) = with(canvas) {
        if (area.isEmpty) return@with
        val saved = save()
        clipRect(area)
        translate(area.exactCenterX(), area.exactCenterY())
        val unit = area.height() / SCENE_HEIGHT
        val width = area.width() / unit
        val available = width * (1f - 2f * EDGE)
        scale(unit, unit)
        val time = ms.toInt()
        val next = rows.indexOfLast { it.line.start <= time + LEAD }.coerceAtLeast(0)
        val row = rows[next].line
        val standalone = beginsSection(next)
        val arrive = ease(time, row.start - LEAD, TURN)
        val closesSection = TitaniumBreaks.afterLine[next].hasSpectrum
        val enter = if (standalone) ease(time, row.start - TitaniumBreaks.ENTER, TitaniumBreaks.ENTER) else 1f
        val leave = if (closesSection) ease(time, row.end, TitaniumBreaks.EXIT) else 0f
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
            val releaseAt = maxOf(line.end + 3750, TitaniumBreaks.afterLine[index].end)
            val release = 1 - ease(time, releaseAt, 1350)
            val opacity = approach * release * section
            if (opacity > 0) drawRow(rows[index], distance, time, opacity, available)
        }
        restoreToCount(sheet)
        val edges = save()
        scale(width, 1f)
        drawRect(-.5f, -255f, -.5f + EDGE, 255f, mask)
        scale(-1f, 1f)
        drawRect(-.5f, -255f, -.5f + EDGE, 255f, mask)
        restoreToCount(edges)
        breaks.draw(this, time, width)
        restoreToCount(saved)
    }

    private fun beginsSection(index: Int) =
        index == 0 || TitaniumBreaks.afterLine[index - 1].hasSpectrum

    private fun Canvas.drawRow(row: Row, distance: Float, time: Int, opacity: Float, available: Float) {
        val focus = (1f - abs(distance)).coerceIn(0f, 1f)
        val visible = opacity * ((1.25f - abs(distance)) / .25f).coerceIn(0f, 1f)
        val base = visible * (.31f + .34f * focus)
        val sung = visible * (.29f + .71f * focus)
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
        for (token in row.tokens) {
            val word = token.word
            val cursor = word.cursor(time)
            if (cursor < word.text.length) {
                ink.color = UNSUNG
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
                val brush = brushes.getOrPut(word.color) {
                    LinearGradient(-10f, 0f, 10f, 0f, word.color, word.color and 0xffffff, Shader.TileMode.CLAMP)
                }
                shift.setTranslate(token.left + position, 0f)
                brush.setLocalMatrix(shift)
                ink.shader = brush
            }
            ink.color = word.color
            val age = time - word.end
            val rest = 1 - .22f * ease(age, if (word.glow) 500 else 120, 520) * focus
            ink.alpha = (255 * sung * rest).toInt()
            if (word.glow && age in 1..1050) {
                val strength = ease(age, 0, 145) * (1 - ease(age, 145, 905)) * sung
                val color = (word.color and 0xffffff) or ((166 * strength).toInt() shl 24)
                ink.setShadowLayer(18f, 0f, 0f, color)
            }
            drawText(word.text, token.left, 0f, ink)
            ink.shader = null
            ink.clearShadowLayer()
        }
        restoreToCount(layer)
    }
}
