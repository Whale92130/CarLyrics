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
        private const val MIN_GAP = 15_000
        const val EXIT = 295
        const val ENTER = 80
        private const val DIGIT_MS = 1_000
        private const val COUNT_IN_MS = 3 * DIGIT_MS
        private const val OPEN_MS = 430
        private const val BANDS = 19
        private const val TITLE = "Titanium"
        private const val ARTIST = "David Guetta  ·  Sia"
        private const val SAMPLE_MS = 40

        // Both the lyric sheet and the spectrum use the same gaps.
        val afterLine = TitaniumScore.lines.mapIndexed { index, line ->
            Gap(line.end, TitaniumScore.lines.getOrNull(index + 1)?.start)
        }
        private val opening = Gap(0, TitaniumScore.lines.first().start)
        val gaps = (listOf(opening) + afterLine).filter { it.hasSpectrum }
    }

    data class Gap(val start: Int, val resume: Int?) {
        val end = resume ?: TitaniumFlow.END.toInt()
        val hasSpectrum = end - start >= MIN_GAP

        fun number(time: Int): Int? {
            if (!hasSpectrum) return null
            val remaining = (resume ?: return null) - time
            return if (remaining in 1..COUNT_IN_MS) 1 + (remaining - 1) / DIGIT_MS else null
        }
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
        textSize = 100f
    }
    private val titleWidth = text.measureText(TITLE) / 100f
    private val artistWidth = text.measureText(ARTIST) / 100f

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

    fun draw(canvas: Canvas, time: Int, sceneWidth: Float) = with(canvas) {
        val gap = gaps.firstOrNull { time in it.start until it.end }
            ?: return@with
        val left = gap.end - time
        val intro = gap.start == 0
        val outro = gap.resume == null
        val open = if (outro) 0f else ease((COUNT_IN_MS + OPEN_MS - left) / OPEN_MS.toFloat())
        val arrivalMs = if (intro) 1250f else 240f
        val fadeIn = ease((time - gap.start - 110) / arrivalMs)
        val fadeOut = if (outro) ease(left / 2900f) else ease((left - 152) / 198f)
        val compact = when {
            intro -> 1f - open
            outro -> ease((time - gap.start - 4650) / 800f)
            else -> 0f
        }
        // Clear the credits before the spectrum moves up around the countdown.
        if (intro) credits(sceneWidth, fadeIn * ease((left - COUNT_IN_MS - OPEN_MS) / 460f))
        if (outro) credits(sceneWidth, ease((time - gap.start - 5450) / 1600f) * fadeOut)
        val opacity = fadeIn * fadeOut
        if (opacity > 0) {
            val layer = save()
            translate(0f, 151f * compact + if (intro) 0f else 119f * (1f - fadeIn))
            // The bars occupy the same width underneath the title and on their own.
            scale(sceneWidth / 810f, 1f)
            for (i in 1 - BANDS until BANDS) {
                val band = abs(i)
                val v = level(time, band)
                // The spectrum opens in the middle to give the count its own space.
                val spread = (1 - band / 18f) * 134 * open
                val x = i * 21f + i.compareTo(0) * spread
                val amplitude = (1f - .5f * band / 18f) * (1f - .68f * open)
                val h = 10f + (208f - 134f * compact) * v * amplitude * fadeIn
                val strength = if (band == 0) 1 - open else 1f
                bars.alpha = (255 * opacity * strength * (.58f + .42f * v)).toInt()
                drawRoundRect(x - 6.7f, -h, x + 6.7f, h, 6.7f, 6.7f, bars)
            }
            restoreToCount(layer)
        }
        gap.number(time)?.let { n ->
            val age = n * DIGIT_MS - left
            val arrival = ease(age / 86f)
            val exit = ease((age - DIGIT_MS + 100) / 100f)
            text.textSize = minOf(316f, sceneWidth * .40f)
            text.color = TitaniumScore.WHITE
            text.alpha = (255 * arrival * (1 - exit)).toInt()
            drawText(n.toString(), 0f, text.textSize * .35f + 14 * (1 - arrival - exit), text)
        }
    }

    private fun Canvas.credits(sceneWidth: Float, opacity: Float) {
        if (opacity <= 0f) return
        text.textSize = minOf(230f, sceneWidth * .90f / titleWidth)
        text.color = TitaniumScore.ICE
        text.alpha = (255 * opacity).toInt()
        drawText(TITLE, 0f, -144f + .36f * text.textSize, text)
        text.textSize = minOf(96f, sceneWidth * .77f / artistWidth)
        text.color = 0xffc5cee4.toInt()
        text.alpha = (235 * opacity).toInt()
        drawText(ARTIST, 0f, 10f + .36f * text.textSize, text)
    }
}
