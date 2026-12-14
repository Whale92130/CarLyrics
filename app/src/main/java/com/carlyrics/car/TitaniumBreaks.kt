package com.carlyrics.car

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs

/** The spectrum and count-in share the lyric clock, including when seeking backwards. */
internal class TitaniumBreaks(assets: AssetManager, font: Typeface) {
    companion object {
        const val MIN_GAP = 3000
        const val EXIT = 295
        const val ENTER = 160
        private const val BEAT = 476 // 126 BPM
        private const val HANDOFF = 90
        private const val BANDS = 19
        private const val SAMPLE_MS = 40
    }

    data class Gap(val start: Int, val resume: Int?) {
        fun number(time: Int): Int? {
            val remaining = (resume ?: return null) - time - HANDOFF
            return if (remaining in 1..3 * BEAT) 1 + (remaining - 1) / BEAT else null
        }
    }

    private val gaps = buildList {
        val lines = TitaniumScore.lines
        add(Gap(0, lines.first().start))
        for (i in 1..lines.lastIndex) {
            val end = lines[i - 1].end
            if (lines[i].start - end >= MIN_GAP) add(Gap(end, lines[i].start))
        }
        add(Gap(lines.last().end, null))
    }

    private val levels = assets.open("titanium.levels").use { it.readBytes() }
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(-386f, 0f, 386f, 0f, intArrayOf(
            0xffb09afa.toInt(), TitaniumScore.ICE, 0xff91f3e2.toInt(),
            TitaniumScore.ICE, 0xffb09afa.toInt()
        ), null, Shader.TileMode.CLAMP)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        textAlign = Paint.Align.CENTER
    }

    private fun ease(value: Float): Float {
        val u = value.coerceIn(0f, 1f)
        return u * u * (3 - 2 * u)
    }

    // Unsigned byte levels are computed offline from the track, never from the microphone.
    private fun level(time: Int, band: Int): Float {
        val i = (time / SAMPLE_MS) * BANDS + band
        val a = levels[i].toInt() and 255
        val b = levels[minOf(i + BANDS, levels.lastIndex)].toInt() and 255
        return (a + (b - a) * (time % SAMPLE_MS).toFloat() / SAMPLE_MS) / 255f
    }

    fun draw(canvas: Canvas, time: Int) = with(canvas) {
        val gap = gaps.firstOrNull { time >= it.start && (it.resume == null || time < it.resume) }
            ?: return@with
        val left = (gap.resume ?: TitaniumFlow.END.toInt()) - time
        val intro = gap.start == 0
        val outro = gap.resume == null
        val open = if (outro) 0f else ease((3 * BEAT + HANDOFF + 430 - left) / 430f)
        val arrivalMs = if (intro) 1250f else 240f
        val fadeIn = ease((time - gap.start - 110) / arrivalMs)
        val fadeOut = if (outro) ease((left - 7500) / 4100f) else ease((left - 152) / 198f)
        val small = if (intro) 1 - open else 0f
        // Clear the artist name before the bars travel up into the count.
        if (intro) credits(fadeIn * ease((left - 1900) / 460f))
        if (outro) credits(ease((time - gap.start - 5450) / 1600f) * ease(left / 2900f))
        val opacity = fadeIn * fadeOut
        if (opacity > 0) {
            val layer = save()
            translate(0f, if (intro) 157 * small else 119 * (1 - fadeIn))
            val size = 1 - .36f * small
            scale(size, size)
            for (i in 1 - BANDS until BANDS) {
                val band = abs(i)
                val v = level(time, band)
                // The spectrum opens in the middle to give the count its own space.
                val spread = (1 - band / 18f) * 104 * open
                val x = i * 21f + i.compareTo(0) * spread
                val amplitude = (1 - .5f * band / 18f) * (1 - .6f * small) * (1 - .68f * open)
                val h = 7f + 146 * v * amplitude * fadeIn
                val strength = if (band == 0) 1 - open else 1f
                bars.alpha = (255 * opacity * strength * (.58f + .42f * v)).toInt()
                drawRoundRect(x - 6.7f, -h, x + 6.7f, h, 6.7f, 6.7f, bars)
            }
            restoreToCount(layer)
        }
        gap.number(time)?.let { n ->
            val age = n * BEAT + HANDOFF - left
            val arrival = ease(age / 86f)
            val exit = if (n == 1) ease((age - BEAT + 150) / 95f) else ease((age - BEAT + 100) / 100f)
            text.textSize = 186f
            text.color = TitaniumScore.WHITE
            text.alpha = (255 * arrival * (1 - exit)).toInt()
            drawText(n.toString(), 0f, 66 + 14 * (1 - arrival - exit), text)
        }
    }

    private fun Canvas.credits(opacity: Float) {
        text.textSize = 90f
        text.color = TitaniumScore.ICE
        text.alpha = (236 * opacity).toInt()
        drawText("Titanium", 0f, 0f, text)
        text.textSize = 34f
        text.color = 0xffb8c3dd.toInt()
        text.alpha = (165 * opacity).toInt()
        drawText("David Guetta  ·  Sia", 0f, 74f, text)
    }
}
