package com.carlyrics.car

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import com.carlyrics.car.AnimatedSong.Companion.BANDS
import com.carlyrics.car.AnimatedSong.Companion.SAMPLE_MS
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Reconstruct both contours from the track clock, including after a seek or pause. */
internal class CircularWave(score: SongScore) {
    private val levels = score.levels
    private val count = 4 * (BANDS - 1)
    private val dx = FloatArray(count) { cos(2 * PI * it / count).toFloat() }
    private val dy = FloatArray(count) { sin(2 * PI * it / count).toFloat() }
    private val energy = FloatArray(BANDS)
    private val path = Path()
    private val echoPath = Path()
    private var builtAt = Int.MIN_VALUE
    private fun gradient(a: Int, b: Int) = SweepGradient(0f, 0f, intArrayOf(a, b, b, a, a), null)
    private val normal = gradient(score.song.palette.getValue("ICE"), score.song.palette.getValue("SUN"))
    private val contrast = score.song.spark?.let { gradient(it.emphasis, LyricFlow.PAPER) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun contour(path: Path, ms: Int, echo: Boolean) {
        val index = (ms / SAMPLE_MS * BANDS).coerceAtMost(levels.size - BANDS)
        val next = minOf(index + BANDS, levels.size - BANDS)
        val mix = ms % SAMPLE_MS / SAMPLE_MS.toFloat()
        for (i in energy.indices) {
            val a = levels[index + i].toInt() and 255
            val b = levels[next + i].toInt() and 255
            energy[i] = (a + (b - a) * mix) / 255f
        }
        // Bass expands the whole loop. Mirror the spectrum around the four quadrants.
        val pulse = (energy[0] + energy[1] + energy[2]) / 3f
        val base = if (echo) 120f + 29f * pulse else 137f + 34f * pulse
        path.rewind()
        var x = 0f
        var y = 0f
        for (i in 0..count + 1) {
            val j = i % count
            val band = abs(j % (count / 2) - (BANDS - 1))
            val radius = base + energy[band] * (if (echo) 52f else 63f)
            val nx = dx[j] * radius
            val ny = dy[j] * radius
            if (i == 1) path.moveTo((x + nx) / 2, (y + ny) / 2)
            if (i > 1) path.quadTo(x, y, (x + nx) / 2, (y + ny) / 2)
            x = nx
            y = ny
        }
        path.close()
    }

    fun draw(canvas: Canvas, time: Int, width: Float, opacity: Float, inverted: Boolean) = with(canvas) {
        if (opacity * 255 < 1f) return@with
        // The two palettes of a Spark wipe share identical geometry.
        if (time != builtAt) {
            contour(echoPath, (time - 95).coerceAtLeast(0), true)
            contour(path, time, false)
            builtAt = time
        }
        stroke.shader = if (inverted) contrast else normal
        val saved = save()
        val scale = minOf(1f, width / 510f)
        scale(scale, scale)
        rotate(-34f + (time % 60000) * .006f)
        stroke.strokeWidth = 2.3f
        stroke.alpha = (opacity * 142).toInt()
        drawPath(echoPath, stroke)
        // Soft outer light without a per-frame blur or offscreen bitmap.
        stroke.strokeWidth = 26f
        stroke.alpha = (opacity * 16).toInt()
        drawPath(path, stroke)
        stroke.strokeWidth = 13f
        stroke.alpha = (opacity * 38).toInt()
        drawPath(path, stroke)
        stroke.strokeWidth = 4.8f
        stroke.alpha = (opacity * 255).toInt()
        drawPath(path, stroke)
        restoreToCount(saved)
    }
}
