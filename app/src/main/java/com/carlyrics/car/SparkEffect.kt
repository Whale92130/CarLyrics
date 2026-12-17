package com.carlyrics.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import org.json.JSONObject
import kotlin.math.hypot

/** Opt-in, hand-timed drops. Windows end on the release, after the disc has closed. */
internal class Spark(json: JSONObject, palette: Map<String, Int>, duration: Long) {
    val fill = palette.getValue(json.getString("fill"))
    val rim = palette.getValue(json.getString("rim"))
    val emphasis = Color.parseColor(json.getString("emphasis"))
    val windows: List<IntRange>

    init {
        val cues = json.getJSONArray("windows_ms")
        require(cues.length() > 0)
        var previous = 0
        windows = List(cues.length()) { index ->
            val cue = cues.getJSONArray(index)
            val start = cue.getInt(0)
            val end = cue.getInt(1)
            require(cue.length() == 2 && start >= previous && end <= duration && end - start >= 1100)
            previous = end
            start until end
        }
    }
}

/** One circular wipe covers the whole app viewport, including playback controls. */
internal class SparkEffect(val colors: Spark) {
    private val circle = Path()

    inline fun draw(canvas: Canvas, time: Int, area: Rect, layer: (Spark?) -> Unit) {
        val window = colors.windows.firstOrNull { time in it }
        if (window == null) {
            layer(null)
            return
        }
        val age = time - window.first
        val attack = (1f - age / 460f).coerceAtLeast(0f)
        val release = (1f - (window.last - time + 1) / 640f).coerceAtLeast(0f)
        val fraction = 1f - attack * attack - release * release
        if (fraction >= 1f) {
            canvas.drawColor(colors.fill)
            layer(colors)
            return
        }
        val extent = hypot(area.width() / 2f, area.height() / 2f)
        val radius = extent * fraction
        if (age in 1 until 380) {
            val origin = canvas.save()
            canvas.translate(area.exactCenterX(), area.exactCenterY())
            val unit = area.height() / 510f
            canvas.scale(unit, unit)
            canvas.launch(age, extent / unit, radius / unit)
            canvas.restoreToCount(origin)
        }
        layer(null)
        if (fraction <= 0f) return
        val saved = canvas.save()
        circle.rewind()
        circle.addCircle(area.exactCenterX(), area.exactCenterY(), radius, Path.Direction.CW)
        canvas.clipPath(circle)
        canvas.drawColor(colors.fill)
        layer(colors)
        canvas.restoreToCount(saved)
    }

    private fun ease(value: Float): Float {
        val u = value.coerceIn(0f, 1f)
        return u * u * (3 - 2 * u)
    }

    private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spark = Path()
    private val rayX = FloatArray(26) { kotlin.math.cos(it * 2.3999632f + .32f) }
    private val rayY = FloatArray(26) { kotlin.math.sin(it * 2.3999632f + .32f) }
    private val speeds = FloatArray(26) { ((it * 13 + 5) % 19) / 18f }

    // A narrow leading edge escapes the disc, then the fill catches up.
    // Use media time alone so seeking or pausing never regenerates the sparks.
    private fun Canvas.launch(age: Int, extent: Float, radius: Float) {
        val t = age / 380f
        val fade = ease(age / 35f) * (1f - ease((age - 95) / 265f))
        val spread = extent * .21f * (1f - (1f - t) * (1f - t)) * (1f - t) * 2.6f
        fun ring(offset: Float, thickness: Float, color: Int, opacity: Float) {
            rim.style = Paint.Style.STROKE
            rim.strokeWidth = thickness
            rim.color = color
            rim.alpha = (255 * fade * opacity).toInt()
            drawCircle(0f, 0f, radius + offset, rim)
        }
        ring(spread, 2.2f, colors.rim, .82f)
        ring(spread * .26f, 3f, colors.fill, .94f)
        ring(1f, 6f * (1f - t), 0xfffffbd5.toInt(), .98f)
        rim.style = Paint.Style.FILL
        for (i in rayX.indices) {
            val x = rayX[i]
            val y = rayY[i]
            val speed = speeds[i]
            val inner = radius + spread * (.34f + speed * .92f)
            val outer = inner + spread * (.21f + .97f * speed)
            val half = (1.15f + speed * 2.5f) * (1f - t)
            spark.rewind()
            spark.moveTo(x * inner - y * half, y * inner + x * half)
            spark.lineTo(x * outer, y * outer)
            spark.lineTo(x * inner + y * half, y * inner - x * half)
            spark.close()
            rim.color = if (i % 4 == 0) colors.rim else colors.fill
            rim.alpha = (fade * 235).toInt()
            drawPath(spark, rim)
        }
    }
}
