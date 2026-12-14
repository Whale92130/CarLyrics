package com.carlyrics.car

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import com.carlyrics.car.TitaniumFlow.Scene.*
import com.carlyrics.media.TrackInfo
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Hand-scored for the 4:05 album recording. All motion uses media time. */
internal class TitaniumFlow(assets: AssetManager) {
    companion object {
        const val START = 0L
        const val END = 245_134L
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
    private val headline = ink.typeface
    private val regular = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val smallBounds = mutableMapOf<String, Rect>()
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
        color: Int = WHITE, shader: Shader? = null, outline: Boolean = false, tilt: Float = 0f, light: Boolean = false
    ) {
        if (height <= 0 || alpha <= 0f) return
        ink.typeface = if (light) regular else headline
        val box = (if (light) smallBounds else bounds).getOrPut(text) { Rect().also { ink.getTextBounds(text, 0, text.length, it) } }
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

    // Neighbouring compositions share a camera move and divider. Each cue is
    // addressable directly so a pause or seek needs no animation history.
    private enum class Scene {
        INTRO, SHOUT, HEAR, FIRST_LOUD, LOUD, QUIET, CRITICIZE, BULLETS, BOUNCE, DOWN, UP,
        ARMOR, FIRE, AIM, CHORUS, REFRAIN, DROP, CUT, FURTHER, GHOST, LOVE,
        RAISE, STONES, BREAK, TITLE, STONE, STONE_LOVES, MACHINE, RUN, GLASS, OUTRO
    }
    private data class Cue(val at: Int, val scene: Scene, val vertical: Boolean = false)

    private val cues = listOf(
        Cue(0, INTRO), Cue(16320, SHOUT), Cue(18670, HEAR),
        Cue(23850, FIRST_LOUD, true), Cue(26060, QUIET), Cue(31350, CRITICIZE),
        Cue(33730, BULLETS), Cue(35780, BOUNCE, true), Cue(39300, DOWN),
        Cue(41050, UP, true), Cue(46500, ARMOR, true), Cue(50640, FIRE),
        Cue(54440, AIM), Cue(58280, FIRE, true), Cue(62170, CHORUS),
        Cue(69780, REFRAIN, true), Cue(77430, DROP, true),
        Cue(92670, CUT), Cue(94700, FURTHER, true), Cue(100110, GHOST),
        Cue(102040, LOVE), Cue(107620, RAISE, true), Cue(110230, STONES),
        Cue(112110, BREAK), Cue(115520, LOUD, true), Cue(117560, QUIET),
        Cue(122690, ARMOR), Cue(126830, FIRE), Cue(130630, AIM),
        Cue(134470, FIRE, true), Cue(138360, CHORUS), Cue(145970, REFRAIN, true),
        Cue(153620, DROP, true), Cue(157410, TITLE), Cue(161230, DROP, true),
        Cue(165030, TITLE), Cue(168860, STONE, true), Cue(170520, MACHINE),
        Cue(172380, RUN), Cue(176360, STONE_LOVES, true), Cue(178190, GLASS),
        Cue(184075, CHORUS), Cue(191695, REFRAIN, true), Cue(199313, CHORUS),
        Cue(206933, REFRAIN, true), Cue(214550, DROP, true),
        Cue(225980, TITLE), Cue(230770, OUTRO, true)
    )

    fun draw(canvas: Canvas, area: Rect, ms: Long) = with(canvas) {
        val saved = save()
        clipRect(area)
        drawColor(0xff080911.toInt())
        translate(area.exactCenterX(), area.exactCenterY())
        val scale = min(area.width() / 1000f, area.height() / 510f)
        scale(scale, scale)
        val t = ms.toFloat()
        val index = cues.indexOfLast { it.at <= ms + 390 }.coerceAtLeast(0)
        val cue = cues[index]
        val local = t - cue.at
        if (index == 0 || local >= 390) {
            scene(cue, local)
        } else {
            val p = ease(local, -390, 780f)
            val vertical = cue.vertical
            val span = if (vertical) 560f else 1040f
            val edge = span * (.5f - p)
            // Pull back to fit both phrases at the midpoint of the pan.
            val open = 4 * p * (1 - p)
            val zoom = 1 - .49f * open
            for (side in 0..1) {
                val layer = save()
                val offset = span * (side - p) * zoom
                val which = cues[index + side - 1]
                val low = if (side == 0) -2000f else edge
                val high = if (side == 0) edge else 2000f
                if (vertical) {
                    clipRect(-2000f, low, 2000f, high)
                    translate(0f, offset)
                } else {
                    clipRect(low, -2000f, high, 2000f)
                    translate(offset, 0f)
                }
                scale(zoom, zoom)
                scene(which, t - which.at)
                restoreToCount(layer)
            }
            if (vertical) rule(0f, edge, 820 * open, 3f, STEEL, open)
            else rule(edge, 0f, 3f, 346 * open, STEEL, open)
        }
        restoreToCount(saved)
    }

    private fun Canvas.scene(cue: Cue, t: Float) {
        when (cue.scene) {
            INTRO, OUTRO, DROP -> instrumental(t, cue.scene)
            ARMOR -> armor(t)
            FIRE -> fire(t)
            AIM -> focus(t)
            CHORUS, REFRAIN -> chorus(t, cue.scene == REFRAIN)
            TITLE -> chorus(t + 3820, true, standalone = true)
            SHOUT, HEAR, FIRST_LOUD, LOUD, QUIET, CRITICIZE, BULLETS, BOUNCE, DOWN, UP -> verse(t, cue.scene)
            CUT, FURTHER, GHOST, LOVE, RAISE, STONES, BREAK -> secondVerse(t, cue.scene)
            STONE, STONE_LOVES, MACHINE, RUN, GLASS -> bridge(t, cue.scene)
        }
    }

    private val strand = Path()
    private fun Canvas.instrumental(t: Float, scene: Scene) {
        val intro = scene == INTRO
        val outro = scene == OUTRO
        val open = if (intro) ease(t, -220, 2000f) else 1f
        val fade = if (outro) 1 - ease(t, 9800, 4350f) else 1f
        val beats = t / BEAT
        val pulse = squared(1 - (beats + 2) % 1)
        val title = if (intro) ease(t, 1700, 2100f) * (1 - ease(t, 11400, 3000f)) else 0f
        val amplitude = (if (intro || outro) 91f else 158f) * open * fade * (1 - .85f * title)
        light(0f, 0f, (.13f + .06f * pulse) * fade * open)
        val baseline = 130 * title
        val width = 565 * open * fade
        fx.style = Paint.Style.STROKE
        for (i in -6..6) {
            val phase = beats * .79f + i * .19f
            val a = sin(phase) * amplitude
            val b = cos(phase * .67f) * amplitude
            val y = baseline + i * 2f * fade * open
            strand.rewind()
            strand.moveTo(-width, baseline)
            strand.cubicTo(-width * .54f, y + a, -width * .42f, y + b, 0f, y)
            strand.cubicTo(width * .42f, y - b, width * .54f, y - a, width, baseline)
            fx.color = STEEL
            fx.strokeWidth = if (i == 0) 2.6f else 1.5f
            fx.alpha = ((if (i == 0) 201 else 65) * open * fade).toInt()
            drawPath(strand, fx)
        }
        fx.style = Paint.Style.FILL
        if (title > 0) {
            val grow = ease(t, 1900, 11200f)
            sheen(grow)
            word("TITANIUM", 0f, -30f, 110 + 74 * grow, title, shader = metal)
            word("DAVID GUETTA   /   SIA", 0f, 178f, 25f, title * ease(t, 3850, 950f), STEEL, light = true)
        }
    }

    private fun sheen(progress: Float) {
        reflection.setTranslate(-395 + progress * 790, 0f)
        metal.setLocalMatrix(reflection)
    }

    // A lead word docks above the larger word, keeping the same optical centre.
    private fun Canvas.pair(t: Float, lead: String, accent: String, beat: Int, color: Int = STEEL,
                            height: Float = 190f, drift: Float = 0f) {
        val dock = ease(t, beat - 350, 450f)
        val enter = brake(progress(t, beat - 90, 480f))
        word(lead, drift, -132 * dock, 84 - 42 * dock, 1f, light = true)
        word(accent, drift, 40 + 109 * (1 - enter), height * (.7f + .3f * enter), enter, color)
    }

    private fun Canvas.verse(t: Float, scene: Scene) {
        when (scene) {
            SHOUT -> {
                val expand = brake(progress(t, 130, 600f))
                val move = ease(t, 590, 490f)
                word("YOU", -256 * expand, -160 * expand, 106 - 68 * expand, 1f, light = true)
                word("SHOUT", 0f, 35 * expand - 54 * move, 62 + 150 * expand - 70 * move,
                    ease(t, 280, 190f), 0xffffb76c.toInt())
                word("IT", 98f, 121f, 48f, ease(t, 790, 160f), light = true)
                word("OUT", 182 + 75 * move, 104f, 87f, ease(t, 890, 235f))
            }
            HEAR -> {
                val hush = ease(t, 830, 880f)
                val say = ease(t, 2010, 680f)
                word("BUT I CAN’T", 0f, -138 * hush - 160 * say, 75 - 35 * hush, 1 - say, light = true)
                word("HEAR", 0f, 9 + 140 * (1 - hush) - 238 * say, 184 - 95 * hush,
                    hush * (1 - ease(t, 2000, 360f)), STEEL, outline = true)
                word("A WORD YOU", 0f, 129 - 253 * say, 39f, ease(t, 1540, 400f), light = true)
                word("SAY", 0f, 46 + 200 * (1 - say), 166 + 50 * ease(t, 2150, 2650f), say, STEEL)
            }
            FIRST_LOUD, LOUD -> {
                val swell = ease(t, 450, 2050f)
                light(0f, 55f, swell * .13f, true)
                pair(t, if (scene == FIRST_LOUD) "I’M TALKING" else "TALKING", "LOUD", 840, 0xffffb76c.toInt(), 135 + 115 * swell)
            }
            QUIET -> {
                val hush = ease(t, 540, 3400f)
                val layer = save()
                val size = 1 - .56f * hush
                scale(size, size)
                pair(t, "NOT SAYING", "MUCH", 760)
                restoreToCount(layer)
            }
            CRITICIZE -> {
                val close = ease(t, 0, 740f)
                for (side in -1..1 step 2) rule(side * (490 - 75 * close), 0f, 3f, 250f, EMBER, .86f)
                word("I’M", 0f, -119 * close, 94 - 55 * close, 1f, light = true)
                word("CRITICIZED", 0f, 145 - 112 * close, 111 + 12 * close, ease(t, 210, 490f))
            }
            BULLETS -> pair(t, "BUT ALL YOUR", "BULLETS", 1190, STEEL, 150f)
            BOUNCE -> {
                val hit = progress(t, 0, BEAT)
                val back = progress(t, 476, BEAT)
                val rest = brake(progress(t, 952, BEAT * 2))
                word("RICOCHET", 162 * hit - 324 * back + 162 * rest, -111 * hit + 222 * back - 111 * rest,
                    104 + 70 * rest, 1f, STEEL, tilt = -5 * (hit - back) + 5 * (back - rest))
            }
            DOWN -> {
                val flight = brake(progress(t, -240, 510f))
                val dock = ease(t, 270, 410f)
                val fall = squared(progress(t, 560, 820f))
                val x = -360 * (1 - flight) - 56 * dock
                word("SHOOT", x, -137 * dock, 137 - 79 * dock, 1f, EMBER)
                word("ME", 101f, -137f, 58f, ease(t, 530, 190f))
                word("DOWN", 0f, -5 + 104 * fall, 171f, ease(t, 600, 250f), STEEL)
            }
            UP -> {
                val rise = brake(progress(t, 690, 760f))
                val air = ease(t, 1590, 3900f)
                word("BUT I GET", 0f, -131 * rise - 49 * air, 88 - 46 * rise, 1 - air, light = true)
                word("UP", 0f, 277 - 241 * rise - 78 * air, 226 - 129 * air, rise, STEEL)
                rule(0f, 174 + 241 * (1 - rise) - 132 * air, 620 * rise * (1 - .65f * air), 3f, STEEL, rise)
            }
            else -> return
        }
    }

    private fun Canvas.secondVerse(t: Float, scene: Scene) {
        when (scene) {
            CUT -> {
                val slice = ease(t, 100, 390f)
                val split = ease(t, 445, 620f)
                word("CUT", -99 * slice, -110 * split, 147 - 74 * split, 1f)
                word("ME", 131f, -110 * split, 70f, ease(t, 315, 240f), light = true)
                rule(-424 + 848 * slice, -48f, 246f, 4f, EMBER, 4 * slice * (1 - slice))
                word("DOWN", 0f, 86f, 174f, ease(t, 755, 340f), STEEL)
            }
            FURTHER -> {
                val start = ease(t, 140, 620f)
                val move = ease(t, 950, 490f)
                val drop = squared(progress(t, 2650, 870f))
                val push = ease(t, 2060, 590f)
                word("BUT IT’S", -222 * start, -20 - 181 * move, 56 - 31 * move, 1 - move, light = true)
                word("YOU", 152f, -20 - 181 * move, 130 - 81 * move, ease(t, 460, 320f) * (1 - move))
                word("WHO’LL HAVE", 0f, 112 - 215 * move - 132 * push, 38f, ease(t, 730, 270f) * (1 - push), light = true)
                word("FURTHER", -134 * push, 75 - 196 * push, 138 - 81 * push, ease(t, 1180, 430f))
                word("TO", 58f, -121f, 39f, ease(t, 2500, 190f), light = true)
                word("FALL", 108f, -9 + 172 * drop, 121 + 29 * (1 - drop), ease(t, 2600, 310f), STEEL)
            }
            GHOST, LOVE -> {
                val ghost = scene == GHOST
                val float = ease(t, 0, 3900f)
                val name = if (ghost) "GHOST" else "HAUNTED"
                val arrive = ease(t, 410, 730f)
                val color = if (ghost) STEEL else 0xffff8989.toInt()
                word(name, 0f, -122 * arrive, 138 - 85 * arrive, 1f, STEEL, outline = ghost)
                val anchor = if (ghost) "TOWN" else "LOVE"
                word(anchor, -126 * float, 42f, 186f, arrive * .12f, color, outline = true)
                word(anchor, 0f, 42f, 186f, arrive * (1 - .33f * float), color)
            }
            RAISE -> {
                val lift = brake(progress(t, 560, 1600f))
                word("RAISE YOUR", 0f, -139 * lift, 83 - 43 * lift, 1f, light = true)
                word("VOICE", 0f, 194 - 155 * lift, 136 + 62 * lift, lift, STEEL)
            }
            STONES -> {
                val dock = ease(t, 390, 700f)
                word("STICKS", -136 * dock, -112 * dock, 152 - 82 * dock, 1f)
                word("AND", 80f, -100f, 38f, ease(t, 710, 300f), light = true)
                word("STONES", 0f, -1 + 66 * dock, 147f, ease(t, 780, 430f), STEEL)
            }
            BREAK -> {
                val grow = ease(t, 250, 440f)
                val crack = ease(t, 690, 420f)
                word("MAY", -304 * grow, -113 * grow, 88 - 48 * grow, 1f, light = true)
                for (side in -1..1 step 2) {
                    val layer = save()
                    translate(19 * side * crack, 11 * side * crack)
                    rotate(side * 4 * crack)
                    if (side < 0) clipRect(-500f, -220f, 25f, 220f)
                    else clipRect(25f, -220f, 500f, 220f)
                    word("BREAK", 0f, -103f, 106f, ease(t, 510, 220f), EMBER)
                    restoreToCount(layer)
                }
                word("MY", -309f, 100f, 43f, crack, light = true)
                word("BONES", 51f, 92f, 152f, crack)
            }
            else -> return
        }
    }

    private fun Canvas.bridge(t: Float, scene: Scene) {
        when (scene) {
            STONE, STONE_LOVES -> {
                val weight = ease(t, 50, 800f)
                pair(t, "STONE", "HEART", 408, 0xffcf7278.toInt(), 178f)
                rule(0f, 150f, 666 * weight, 6f, STEEL, weight)
                if (scene == STONE_LOVES) {
                    val lift = ease(t, 960, 380f)
                    word("LOVES", 0f, 193f, 32f, lift, light = true)
                }
            }
            MACHINE -> pair(t, "MACHINE", "GUN", 540)
            RUN -> {
                val dock = ease(t, 305, 680f)
                val run = ease(t, 1310, 610f)
                val depart = squared(progress(t, 2020, 2090f))
                word("FIRING", 0f, -118 * dock - 155 * run, 169 - 87 * dock, 1 - run, EMBER)
                word("AT THE ONES", 0f, 60 - 181 * run, 50 - 11 * run, ease(t, 670, 320f), light = true)
                word("WHO", -252f, 141 - 30 * run, 39f, run, light = true)
                word("RUN", 40 + 178 * depart, 46f, 204f, ease(t, 1700, 300f), STEEL, tilt = -4 * depart)
            }
            GLASS -> {
                val rise = ease(t, 560, 680f)
                val slide = ease(t, 950, 4440f)
                sheen(slide)
                word("BULLETPROOF", 0f, -144 * rise, 141 - 90 * rise, 1f, shader = metal)
                word("GLASS", 0f, 40f, 204f, ease(t, 970, 420f), STEEL, outline = true)
                val layer = save()
                val x = -620 + 1240 * slide
                skew(-.34f, 0f)
                clipRect(x - 110, -94f, x + 110, 173f)
                skew(.34f, 0f)
                word("GLASS", 0f, 40f, 204f, rise * .72f, shader = metal)
                restoreToCount(layer)
            }
            else -> return
        }
    }

    private fun Canvas.armor(t: Float) {
        val lock = ease(t, 300, 300f)
        val clear = ease(t, 1750, 380f)
        val alpha = 1 - clear
        light(0f, 25f, lock * alpha * .16f)
        word("I’M", 0f, -115 * lock - 120 * clear, 128 - 76 * lock, ease(t, -390, 390f) * alpha)
        // The impact streak reverses direction while the plate stays perfectly still.
        val impact = progress(t, 500, BEAT)
        val streak = if (impact < .44f) impact / .44f else (1 - impact) / .56f
        rule(-590 + 230 * streak, 18f - 80 * clear, 130 * streak, 6f, WHITE, alpha)
        reflection.setTranslate(-420 + 840 * ease(t, 620, 980f), 0f)
        word("BULLETPROOF", 0f, 18 + 140 * (1 - lock) - 140 * clear, 148f,
            squared(lock) * alpha, shader = metal.apply { setLocalMatrix(reflection) })

        val empty = ease(t, 1980, 240f)
        val lift = ease(t, 2420, 440f)
        val loss = squared(progress(t, 3280, 1280f))
        val fade = 1 - ease(t, 3930, 600f)
        word("NOTHING", -36 * lift, 50 * (1 - empty) - 123 * lift, 170 - 113 * lift,
            empty * fade, WHITE, outline = true)
        word("TO", 102f, -123f, 57f, ease(t, 2720, 165f) * fade)
        word("LOSE", 0f, 33 + 290 * loss, 204 - 135 * loss, ease(t, 2770, 260f) * (1 - loss) * fade, STEEL)
    }

    private fun Canvas.fire(time: Float) {
        // The second call pushes farther into the distance than the first.
        for (i in 0..1) {
            val t = time - i * 4 * BEAT
            if (t < -390 || t > 2350) continue
            val ignite = ease(t, if (i == 0) -390 else -200, 375f)
            val lift = ease(t, 230, 400f)
            val away = squared(progress(t, 710, if (i == 0) 1220f else 1780f))
            val depth = 1 - .92f * away
            val drift = (if (i == 0) 180 else -180) * away
            val fade = if (i == 0) 1 - ease(t, 1490, 440f) else 1f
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
        val x = -210 + 377 * a - 342 * b + 175 * settle
        val y = 215 - 335 * a + 238 * b - 118 * settle
        word("RICOCHET", x, y - vanish * 120, 122 + 67 * settle,
            ease(t, -390, 360f) * (1 - vanish), STEEL, tilt = -6 * (1 - a) + 5 * (a - b))
        val close = ease(t, 2280, 500f)
        val fade = 1 - ease(t, 3900, 300f)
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

    private fun Canvas.chorus(t: Float, finale: Boolean, standalone: Boolean = false) {
        if (!standalone && t < 4100) refusal(t)
        val reveal = ease(t, 4580, 465f)
        val bar = ease(t, 3790, 880f)
        val catch = if (standalone) ease(t, 3430, 390f) else ease(t, 2480, 260f)
        light(166 * (1 - bar), 170 - 160 * bar, (.13f + .11f * bar) * catch)
        val width = 866 * catch
        val lineY = 174 - 141 * bar
        rule(0f, lineY - 124 * reveal, width, 5f, STEEL, catch * (1 - reveal))
        if (reveal > 0) rule(0f, lineY + 124 * reveal, width, 5f, STEEL, 1 - reveal)

        val declare = ease(t, if (standalone) 3430 else 3820, 320f)
        val rise = ease(t, 4310, 395f)
        val titleY = 33f
        word("I", -116 + 64 * rise, -42 - 93 * rise, 117 - 68 * rise, declare, light = true)
        word("AM", 35 - 18 * rise, -42 - 93 * rise, 117 - 68 * rise, ease(t, 4090, 200f), light = true)
        if (reveal > 0) {
            val saved = save()
            val half = 130 * reveal
            clipRect(-500f, titleY - half, 500f, titleY + half)
            val sustain = ease(t, 4660, 6 * BEAT)
            sheen(sustain)
            val size = 160 + sustain * (if (finale) 58 else 37)
            if (finale) word("TITANIUM", 0f, titleY, size + 52 * (1 - sustain),
                .24f * (1 - sustain), STEEL, outline = true)
            word("TITANIUM", 0f, titleY, size, 1f, shader = metal)
            restoreToCount(saved)
        }
    }

    private fun Canvas.refusal(t: Float) {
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
            size, ease(t, -390, 350f) * alpha)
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
        word("FALL", 209 - shift, -251 + 314 * drop, 216f,
            ease(t, 2280, 303f) * hold)
    }
}
