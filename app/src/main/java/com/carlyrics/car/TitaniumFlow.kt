package com.carlyrics.car

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import com.carlyrics.media.TrackInfo
import kotlin.math.min

/** A hand-scored passage of the 4:05 album recording. All motion uses media time. */
internal class TitaniumFlow(assets: AssetManager) {
    companion object {
        const val START = 45_900L
        const val END = 76_950L
        private const val BEAT = 60_000f / 126
        private const val WHITE = 0xFFF8F4EB.toInt()
        private const val STEEL = 0xFFBADCFB.toInt()
        private const val EMBER = 0xFFFF4525.toInt()

        fun matches(track: TrackInfo): Boolean {
            val title = track.title.lowercase()
            return title.startsWith("titanium") && "remix" !in title && "live" !in title &&
                track.artist?.contains("Guetta", ignoreCase = true) == true &&
                (track.durationMillis ?: 0L) in 243_000L..247_000L
        }
    }

    // Measure each complete word once. Every transform preserves its kerning and baseline.
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.createFromAsset(assets, "fonts/Anton.ttf")
        textSize = 128f
    }
    private val bounds = mutableMapOf<String, Rect>()
    private val fx = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heat = RadialGradient(0f, 0f, 1f, EMBER, 0x00FF2000, Shader.TileMode.CLAMP)
    private val cold = RadialGradient(0f, 0f, 1f, 0xFF6096D0.toInt(), 0x00305888, Shader.TileMode.CLAMP)
    private val reflection = Matrix()
    private val metal = LinearGradient(
        -130f, -100f, 130f, 0f,
        intArrayOf(0xff8aabcf.toInt(), 0xffd3eaff.toInt(), -1, 0xffa0bddb.toInt(), 0xffeaf4ff.toInt()),
        floatArrayOf(0f, .34f, .49f, .67f, 1f), Shader.TileMode.CLAMP
    )
    private val flame = LinearGradient(
        0f, -76f, 0f, 38f, intArrayOf(0xffffbc57.toInt(), EMBER, 0xffe5140a.toInt()),
        null, Shader.TileMode.CLAMP
    )

    private fun progress(t: Float, start: Int, duration: Float) = ((t - start) / duration).coerceIn(0f, 1f)
    private fun ease(t: Float, start: Int, duration: Float): Float {
        val v = progress(t, start, duration)
        return v * v * (3 - 2 * v)
    }
    private fun squared(v: Float) = v * v
    private fun brake(v: Float) = 1 - squared(1 - v)

    private fun Canvas.word(
        text: String, x: Float, y: Float, height: Float, alpha: Float,
        color: Int = WHITE, shader: Shader? = null, outline: Boolean = false, tilt: Float = 0f
    ) {
        if (height <= 0 || alpha <= 0f) return
        val box = bounds.getOrPut(text) { Rect().also { ink.getTextBounds(text, 0, text.length, it) } }
        val scale = min(height / box.height(), 890f / box.width())
        val saved = save()
        translate(x, y)
        rotate(tilt)
        scale(scale, scale)
        ink.shader = shader
        ink.color = color
        ink.alpha = (255 * alpha.coerceAtMost(1f)).toInt()
        ink.style = if (outline) Paint.Style.STROKE else Paint.Style.FILL
        ink.strokeWidth = if (height < 90) 5f else 2.5f
        drawText(text, -box.exactCenterX(), -box.exactCenterY(), ink)
        restoreToCount(saved)
    }

    private fun Canvas.light(x: Float, y: Float, strength: Float, hot: Boolean = false) {
        if (strength <= 0) return
        val saved = save()
        translate(x, y)
        scale(605f, 365f)
        fx.shader = if (hot) heat else cold
        fx.alpha = (255 * strength).toInt()
        drawCircle(0f, 0f, 1f, fx)
        fx.shader = null
        restoreToCount(saved)
    }

    private fun Canvas.rule(x: Float, y: Float, width: Float, thickness: Float, color: Int, alpha: Float) {
        fx.color = color
        fx.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        drawRect(x - width / 2, y - thickness / 2, x + width / 2, y + thickness / 2, fx)
    }

    fun draw(canvas: Canvas, area: Rect, ms: Long) = with(canvas) {
        val saved = save()
        clipRect(area)
        drawColor(0xff080911.toInt())
        translate(area.exactCenterX(), area.exactCenterY())
        val scale = min(area.width() / 1000f, area.height() / 510f)
        scale(scale, scale)
        val t = ms.toFloat()
        if (ms < 50200) armor(t)
        if (ms in 49900..54050) fire(t - 50100)
        if (ms in 53700..57850) focus(t - 53900)
        if (ms in 57540..61690) fire(t - 57740)
        if (ms in 61340..69200) chorus(t - 61540, false)
        if (ms >= 68950) chorus(t - 69150, true)
        restoreToCount(saved)
    }

    private fun Canvas.armor(t: Float) {
        val lock = ease(t, 46200, 300f)
        val clear = ease(t, 47650, 380f)
        val alpha = 1 - clear
        light(0f, 25f, lock * alpha * .16f)
        word("I’M", 0f, -115 * lock - 120 * clear, 128 - 76 * lock, ease(t, 45900, 210f) * alpha)
        // The impact streak reverses direction while the plate stays perfectly still.
        val impact = progress(t, 46400, BEAT)
        val streak = if (impact < .44f) impact / .44f else (1 - impact) / .56f
        rule(-590 + 230 * streak, 18f - 80 * clear, 130 * streak, 6f, WHITE, alpha)
        reflection.setTranslate(-420 + 840 * ease(t, 46520, 980f), 0f)
        word("BULLETPROOF", 0f, 18 + 140 * (1 - lock) - 140 * clear, 148f,
            squared(lock) * alpha, shader = metal.apply { setLocalMatrix(reflection) })

        val empty = ease(t, 47880, 240f)
        val lift = ease(t, 48320, 440f)
        val loss = squared(progress(t, 49180, 900f))
        val fade = 1 - ease(t, 49450, 570f)
        word("NOTHING", -36 * lift, 50 * (1 - empty) - 123 * lift, 170 - 113 * lift,
            empty * fade, WHITE, outline = true)
        word("TO", 102f, -123f, 57f, ease(t, 48620, 165f) * fade)
        word("LOSE", 0f, 33 + 290 * loss, 204 - 135 * loss, ease(t, 48670, 260f) * (1 - loss) * fade, STEEL)
    }

    private fun Canvas.fire(time: Float) {
        // The second call pushes farther into the distance than the first.
        for (i in 0..1) {
            val t = time - i * 4 * BEAT
            if (t < -200 || t > 2050) continue
            val ignite = ease(t, -200, 335f)
            val lift = ease(t, 230, 400f)
            val away = squared(progress(t, 710, 1220f))
            val depth = 1 - .92f * away
            val drift = (if (i == 0) 180 else -180) * away
            val fade = 1 - ease(t, 1490, 440f)
            light(0f, 124 - 185 * lift, .33f * ignite * fade, hot = true)
            word("FIRE", drift, (1 - ignite) * 230 - 124 * lift * depth,
                (245 - 175 * lift) * depth, ignite * fade, shader = flame)
            val rise = brake(progress(t, 410, 340f))
            word("AWAY", drift, (45 + 145 * (1 - rise)) * depth,
                (if (i == 0) 190f else 217f) * depth, rise * fade, 0xffffe6cd.toInt())
        }
    }

    private fun Canvas.focus(t: Float) {
        // Two changes in direction on consecutive beats, then all travel stops for AIM.
        val a = progress(t, -180, BEAT)
        val b = progress(t, 296, BEAT)
        val settle = brake(progress(t, 772, BEAT))
        val vanish = ease(t, 1360, 355f)
        val x = -610 + 777 * a - 342 * b + 175 * settle
        val y = 215 - 335 * a + 238 * b - 118 * settle
        word("RICOCHET", x, y - vanish * 120, 122 + 67 * settle,
            ease(t, -180, 255f) * (1 - vanish), STEEL, tilt = -6 * (1 - a) + 5 * (a - b))
        val close = ease(t, 2280, 500f)
        val fade = 1 - ease(t, 3570, 300f)
        val spacing = 255 - 128 * close
        val size = 79 - 38 * close
        word("YOU", -spacing, -138 * close, size, ease(t, 1500, 200f) * fade)
        word("TAKE", 0f, -138 * close, size, ease(t, 1870, 200f) * fade)
        word("YOUR", spacing, -138 * close, size, ease(t, 2180, 200f) * fade)
        val aim = ease(t, 2500, 350f)
        val gap = 446 - 214 * aim
        for (edge in -1..1 step 2) rule(edge * gap, 33f, 5f, 204 * close, EMBER, close * fade)
        word("AIM", 0f, 33f, 213f, aim * fade, WHITE)
    }

    private fun Canvas.chorus(t: Float, finale: Boolean) {
        // A single horizontal launch. The phrase compresses into a header on contact.
        val ready = ease(t, -65, 210f)
        val flight = progress(t, 110, 315f)
        val launch = brake(flight)
        val land = ease(t, 410, 320f)
        val exit = ease(t, 1420, 280f)
        val alpha = 1 - exit
        val y = -134 * land - 134 * exit
        val size = 109 - 53 * land
        val x = -710 * (1 - launch)
        val dock = ease(t, 320, 142f)
        word("YOU", -265 * ready + 126 * land, y - 127 * ready * (1 - dock),
            size, ease(t, -170, 170f) * alpha)
        // The moving baseline keeps the launch clear of YOU until the words line up.
        val launchY = y + 55 * (1 - launch)
        val tail = 365 * (1 - ease(t, 217, 118f))
        rule(x - 158 - tail / 2, launchY, tail, 9f, EMBER, alpha)
        word("SHOOT", x, launchY, size, ease(t, 110, 95f) * alpha, EMBER)
        word("ME", 273 - 151 * land, y, size, ease(t, 348, 135f) * alpha)
        val down = squared(progress(t, 570, 420f))
        val sink = squared(progress(t, 1450, 350f))
        word("DOWN", 0f, -11 + 90 * down + 260 * sink, 142 + 70 * down,
            ease(t, 633, 205f) * alpha, STEEL)

        // FALL accelerates into the brace. The line arrests it and becomes the title reveal.
        // Move the refusal to the left, leaving a full-height drop on the right.
        val resist = ease(t, 1980, 350f)
        val lift = ease(t, 3550, 415f)
        val hold = 1 - lift
        val shift = -110 * lift
        word("BUT", -192 - 140 * resist + shift, -32f, 87f,
            ease(t, 1550, 200f) * hold)
        word("I", -68 - 322 * resist + shift, -32 + 139 * ease(t, 1900, 231f), 87 + 29 * resist,
            ease(t, 1810, 165f) * hold)
        word("WON’T", 110 - 310 * resist + shift, -32 + 139 * ease(t, 1900, 231f), 87 + 29 * resist,
            ease(t, 1980, 210f) * hold, STEEL)
        val drop = squared(progress(t, 2280, BEAT))
        val catch = ease(t, 2480, 260f)
        val bar = ease(t, 3790, 880f)
        val reveal = ease(t, 4580, 465f)
        val ending = 1 - ease(t, if (finale) 7300 else 7170, 490f)
        light(166 * (1 - bar), 170 - 160 * bar, (.13f + .11f * bar) * catch * ending)
        val width = 866 * catch
        val lineY = 174 - 141 * bar
        rule(0f, lineY - 124 * reveal, width, 6f, STEEL, catch * (1 - reveal))
        if (reveal > 0) rule(0f, lineY + 124 * reveal, width, 6f, STEEL, 1 - reveal)
        word("FALL", 209 - shift, -251 + 314 * drop, 216f,
            ease(t, 2280, 303f) * hold)

        val declare = ease(t, 3820, 240f)
        val rise = ease(t, 4310, 395f)
        val titleY = 33f
        word("I", -100 + 57 * rise, -42 - 93 * rise, 117 - 68 * rise, declare * ending)
        word("AM", 26 - 12 * rise, -42 - 93 * rise, 117 - 68 * rise, ease(t, 4090, 200f) * ending)
        if (reveal > 0) {
            val saved = save()
            val half = 130 * reveal
            clipRect(-500f, titleY - half, 500f, titleY + half)
            val sustain = ease(t, 4660, 5 * BEAT)
            reflection.setTranslate(-395 + sustain * 790, 0f)
            metal.setLocalMatrix(reflection)
            word("TITANIUM", 0f, titleY, 169 + sustain * (if (finale) 61 else 39),
                ending, shader = metal)
            restoreToCount(saved)
        }
    }
}
