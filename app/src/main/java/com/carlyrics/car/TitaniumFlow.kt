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
        private const val PAPER = 0xff080911.toInt()
        private const val UNSUNG = 0xffb8c3dd.toInt()
        private const val PITCH = 151f
        private const val LEAD = 530
        private const val TURN = 760
        private const val BREAK = 5200

        fun matches(track: TrackInfo): Boolean {
            val title = track.title.lowercase()
            return title.startsWith("titanium") && "remix" !in title && "live" !in title &&
                track.artist?.contains("Guetta", ignoreCase = true) == true &&
                (track.durationMillis ?: 0L) in 243_000L..247_000L
        }
    }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.createFromAsset(assets, "fonts/Manrope-ExtraBold.ttf")
        textSize = 90f
    }
    private val mask = Paint()
    private val edge = LinearGradient(-500f, 0f, -402f, 0f, PAPER, PAPER and 0xffffff, Shader.TileMode.CLAMP)
    private val shift = Matrix()
    private val brushes = mutableMapOf<Int, LinearGradient>()

    private data class Token(val word: Word, val left: Float, val stops: FloatArray)
    private data class Row(
        val line: Line, val tokens: List<Token>, val width: Float, val scale: Float,
        val previewEnd: Float, val historyStart: Float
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
        // The font size stays fixed throughout each line, including while it scrolls.
        val scale = if (line.pan == null) min(1.07f, 855f / width) else 1.09f
        // Fit complete words above and below the active line, even for a long pan.
        val preview = tokens.last { (it.left + it.stops.last()) * scale <= 860f }
        val history = tokens.first { (width - it.left) * scale <= 860f }
        Row(line, tokens, width * scale, scale, preview.left + preview.stops.last(), history.left)
    }

    private fun ease(time: Int, start: Int, duration: Int): Float {
        val u = ((time - start).toFloat() / duration).coerceIn(0f, 1f)
        return u * u * (3 - 2 * u)
    }

    fun draw(canvas: Canvas, area: Rect, ms: Long) = with(canvas) {
        val saved = save()
        clipRect(area)
        drawColor(PAPER)
        translate(area.exactCenterX(), area.exactCenterY())
        val unit = min(area.width() / 1000f, area.height() / 510f)
        scale(unit, unit)
        val time = ms.toInt()
        val next = rows.indexOfLast { it.line.start <= time + LEAD }.coerceAtLeast(0)
        val row = rows[next].line
        val standalone = beginsSection(next)
        val arrive = ease(time, row.start - LEAD, TURN)
        val center = if (standalone) next.toFloat() else next - 1 + arrive
        for (index in maxOf(0, next - 2)..minOf(rows.lastIndex, next + 1)) {
            if (index > next && beginsSection(index)) continue
            if (index < next && (standalone || beginsSection(index + 1))) continue
            val distance = index - center
            if (abs(distance) >= 1.42f) continue
            val line = rows[index].line
            val approach = ease(time, line.start - 5100, 1300)
            val release = when {
                index < rows.lastIndex && repeats(index + 1) ->
                    1 - ease(time, line.end + 1850, rows[index + 1].line.start - LEAD - line.end - 1850)
                index == rows.lastIndex || beginsSection(index + 1) -> 1 - ease(time, line.end + 1350, 1600)
                else -> 1 - ease(time, line.end + 3750, 1350)
            }
            val enter = if (standalone) ease(time, row.start - LEAD, LEAD) else 1f
            val opacity = approach * release * enter
            if (opacity > 0) drawRow(rows[index], distance, time, opacity)
        }
        // Feather only the margins, so a long line never hits a hard crop.
        mask.shader = edge
        drawRect(-2000f, -500f, -402f, 500f, mask)
        scale(-1f, 1f)
        drawRect(-2000f, -500f, -402f, 500f, mask)
        scale(-1f, 1f)
        credits(time)
        restoreToCount(saved)
    }

    private fun repeats(index: Int): Boolean {
        if (index == 0) return false
        val a = rows[index - 1].line
        val b = rows[index].line
        return b.start - a.end > 3000 && a.words.size == b.words.size &&
            a.words.indices.all { a.words[it].text == b.words[it].text }
    }

    private fun beginsSection(index: Int) =
        index == 0 || rows[index].line.start - rows[index - 1].line.end > BREAK || repeats(index)

    private fun Canvas.drawRow(row: Row, distance: Float, time: Int, opacity: Float) {
        val focus = (1f - abs(distance)).coerceAtLeast(0f)
        val visible = opacity * ((1.42f - abs(distance)) / .42f).coerceIn(0f, 1f)
        val base = visible * (.255f + .345f * focus)
        val sung = visible * (.22f + .78f * focus)
        val pan = row.line.pan
        val x = if (pan == null) -row.width / 2 else {
            val travel = (row.width - 758f).coerceAtLeast(0f)
            val active = -row.width / 2 + travel * (.5f - ease(time, pan.first, pan.last - pan.first))
            val rest = if (distance > 0) -row.previewEnd * row.scale / 2
                else -(row.width + row.historyStart * row.scale) / 2
            active * focus + rest * (1 - focus)
        }
        val layer = save()
        translate(x, distance * PITCH + 29 * row.scale)
        scale(row.scale, row.scale)
        for (token in row.tokens) {
            val word = token.word
            val partial = if (distance > 0) token.left >= row.previewEnd else token.left < row.historyStart
            val opacityToken = if (partial) focus else 1f
            if (opacityToken <= 0f) continue
            val cursor = word.cursor(time)
            if (cursor < word.text.length) {
                ink.color = UNSUNG
                ink.alpha = (255 * base * opacityToken).toInt()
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
            ink.alpha = (255 * sung * rest * opacityToken).toInt()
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

    private fun Canvas.credits(time: Int) {
        val opacity = when {
            time < 15600 -> ease(time, 0, 1550) * (1 - ease(time, 13300, 2300))
            time in 80500..91600 -> ease(time, 80500, 1550) * (1 - ease(time, 89200, 2400))
            time in 217500..225600 -> ease(time, 217500, 1500) * (1 - ease(time, 223700, 1900))
            time > 233000 -> ease(time, 233000, 1800) * (1 - ease(time, 240890, 4150))
            else -> 0f
        }
        if (opacity == 0f) return
        ink.textAlign = Paint.Align.CENTER
        ink.color = TitaniumScore.ICE
        ink.alpha = (opacity * 236).toInt()
        drawText("Titanium", 0f, 0f, ink)
        ink.textSize = 34f
        ink.color = UNSUNG
        ink.alpha = (opacity * 165).toInt()
        drawText("David Guetta  ·  Sia", 0f, 74f, ink)
        ink.textSize = 90f
        ink.textAlign = Paint.Align.LEFT
    }
}
