package com.carlyrics.car

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface

/** The spectrum and count-in share the lyric clock, including when seeking backwards. */
internal class SongBreaks(score: SongScore, font: Typeface) {
    companion object {
        private const val MIN_GAP = 8_000
        const val EXIT = 295
        const val ENTER = 80
        private const val DIGIT_MS = 1_000
        private const val COUNT_IN_MS = 3 * DIGIT_MS
        private const val OPEN_MS = 430
        private const val CARD_FADE_MS = 210
    }

    private val title = score.song.title
    private val artist = score.song.artist
    val afterLine = score.lines.mapIndexed { index, line ->
        val next = score.lines.getOrNull(index + 1)
        Gap(line.end, next?.start ?: score.song.duration.toInt(), outro = next == null)
    }
    private val opening = Gap(0, score.lines.first().start)
    // End short credits before the first lyric starts moving into view.
    private val cardEnd = opening.end - ENTER
    val gaps = (listOf(opening) + afterLine).filter { it.hasSpectrum }

    data class Gap(val start: Int, val end: Int, val outro: Boolean = false) {
        val hasSpectrum = end - start >= MIN_GAP

        fun number(time: Int): Int? {
            if (!hasSpectrum || outro) return null
            val remaining = end - time
            return if (remaining in 1..COUNT_IN_MS) 1 + (remaining - 1) / DIGIT_MS else null
        }
    }

    private val accent = score.song.palette.getValue("ICE")
    private val wave = CircularWave(score)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        textAlign = Paint.Align.CENTER
        textSize = 100f
    }
    private val titleWidth = text.measureText(title) / 100f
    private val artistWidth = text.measureText(artist) / 100f

    private fun ease(value: Float): Float {
        val u = value.coerceIn(0f, 1f)
        return u * u * (3 - 2 * u)
    }

    fun stillTitle(time: Long): Boolean =
        !opening.hasSpectrum && time < cardEnd - CARD_FADE_MS - 200

    fun footerReserve(time: Long): Float {
        // Resizing the canvas under a visible title changes glyph measurements on every frame.
        // Switch layouts while the short card and incoming line are both invisible.
        if (!opening.hasSpectrum && time < opening.end) return if (time < cardEnd) 0f else 1f
        val outside = maxOf(opening.end - time, time - afterLine.last().start)
        return 1f - ease(outside / 550f)
    }

    fun draw(canvas: Canvas, time: Int, sceneWidth: Float, drop: Spark?) = with(canvas) {
        // A short intro still gets credits, without a countdown.
        if (!opening.hasSpectrum && time < cardEnd) {
            credits(sceneWidth, ease((cardEnd - time) / CARD_FADE_MS.toFloat()))
            return@with
        }
        val gap = gaps.firstOrNull { time >= it.start && time < it.end }
            ?: return@with
        val left = gap.end - time
        val intro = gap.start == 0
        val outro = gap.outro
        // Leave the lyric exit and entrance clear, even during a qualifying break.
        val ageMs = time - gap.start
        val enter = ease((ageMs - if (intro) 0 else EXIT) / 550f)
        val leave = if (outro) ease(left / 2200f) else ease((left - ENTER) / 360f)
        val card = when {
            intro -> ease((left - COUNT_IN_MS - OPEN_MS) / 460f)
            outro -> ease((ageMs - 5450) / 1600f)
            else -> 0f
        }
        wave.draw(canvas, time, sceneWidth, enter * leave * (1f - .56f * card), drop != null)
        if (intro) credits(sceneWidth, ease(time / 600f) * card)
        if (outro) credits(sceneWidth, card * ease(left / 2900f))
        gap.number(time)?.let { n ->
            val age = n * DIGIT_MS - left
            val arrival = ease(age / 86f)
            val exit = ease((age - DIGIT_MS + 100) / 100f)
            text.textSize = minOf(212f, sceneWidth * .32f)
            text.color = drop?.emphasis ?: SongScore.WHITE
            text.alpha = (255 * arrival * (1 - exit)).toInt()
            drawText(n.toString(), 0f, text.textSize * .35f + 14 * (1 - arrival - exit), text)
        }
    }

    private fun Canvas.credits(sceneWidth: Float, opacity: Float) {
        if (opacity <= 0f) return
        text.textSize = minOf(225f, sceneWidth * .87f / titleWidth)
        text.setShadowLayer(14f, 0f, 0f, LyricFlow.PAPER)
        text.color = accent
        text.alpha = (255 * opacity).toInt()
        drawText(title, 0f, -65f + .36f * text.textSize, text)
        text.textSize = minOf(96f, sceneWidth * .77f / artistWidth)
        text.color = 0xffc5cee4.toInt()
        text.alpha = (235 * opacity).toInt()
        drawText(artist, 0f, 82f + .36f * text.textSize, text)
        text.clearShadowLayer()
    }
}
