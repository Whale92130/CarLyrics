package com.carlyrics.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import com.carlyrics.media.TrackInfo
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** A hand-scored passage of the 4:05 album recording. All motion uses media time. */
internal class TitaniumFlow {
    companion object {
        const val START = 45_900L
        const val END = 76_950L
        private const val BEAT = 60_000.0 / 126
        private const val ICE = 0x70EDFF
        private const val FIRE = 0xFF785A
        private const val GOLD = 0xFFD266
        private const val LILAC = 0xBC97FF
        private const val PAPER = 0xFFF9F0

        fun matches(track: TrackInfo): Boolean {
            val title = track.title.lowercase()
            return title.startsWith("titanium") && "remix" !in title && "live" !in title &&
                track.artist?.contains("Guetta", ignoreCase = true) == true &&
                (track.durationMillis ?: 0L) in 243_000L..247_000L
        }
    }

    // Lead-ins contract into a small line above the stressed word. Negative sweep reverses travel.
    private class Phrase(
        val start: Int, val lead: String, val hit: Int, val word: String,
        val accent: Int, val sweep: Int = 1
    ) {
        val advances = FloatArray(word.length)
        var width = 0f
        val parts = lead.split(' ')
        val partWidths = FloatArray(parts.size)
        var leadWidth = 0f
    }

    private val phrases = arrayOf(
        Phrase(46110, "I’M", 46450, "BULLETPROOF", ICE),
        Phrase(47980, "NOTHING TO", 48870, "LOSE", LILAC, -1),
        Phrase(50100, "FIRE", 50660, "AWAY", FIRE),
        Phrase(51960, "FIRE", 52550, "AWAY", GOLD, -1),
        Phrase(53900, "", 53900, "RICOCHET", ICE),
        Phrase(55550, "YOU TAKE YOUR", 56620, "AIM", LILAC, -1),
        Phrase(57740, "FIRE", 58200, "AWAY", FIRE),
        Phrase(59600, "FIRE", 60210, "AWAY", GOLD, -1),
        Phrase(61540, "YOU SHOOT ME", 62260, "DOWN", LILAC),
        Phrase(63220, "BUT I WON’T", 64100, "FALL", FIRE, -1),
        Phrase(65500, "I AM", 66300, "TITANIUM", ICE),
        Phrase(69150, "YOU SHOOT ME", 69880, "DOWN", LILAC, -1),
        Phrase(70870, "BUT I WON’T", 71750, "FALL", FIRE),
        Phrase(73120, "I AM", 73950, "TITANIUM", GOLD)
    )
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        textSize = 100f
    }
    private val glow = Paint()
    private val halos = listOf(ICE, LILAC, FIRE, GOLD).associateWith {
        RadialGradient(0f, 0f, 520f, it or 0xff000000.toInt(), it, Shader.TileMode.CLAMP)
    }

    init {
        for (p in phrases) {
            ink.getTextWidths(p.word, p.advances)
            p.width = p.advances.sum()
            for (i in p.parts.indices) {
                p.partWidths[i] = ink.measureText(p.parts[i])
            }
            p.leadWidth = p.partWidths.sum() + 24f * p.parts.lastIndex
        }
    }

    private fun ease(t: Float): Float {
        val v = t.coerceIn(0f, 1f)
        return v * v * (3 - 2 * v)
    }

    fun draw(canvas: Canvas, area: Rect, ms: Long) {
        val saved = canvas.save()
        canvas.clipRect(area)
        canvas.drawColor(0xff080911.toInt())
        canvas.translate(area.exactCenterX(), area.exactCenterY())
        val scale = min(area.width() / 1000f, area.height() / 500f)
        canvas.scale(scale, scale)
        val phase = (ms / BEAT) % 1.0
        val pulse = (1f - ease((phase * 2.6).toFloat()))
        for ((i, p) in phrases.withIndex()) {
            val end = phrases.getOrNull(i + 1)?.start?.toLong() ?: END - 120
            if (ms < p.start - 150 || ms >= end + 120) continue
            val enter = ease((ms - p.start + 150) / 295f)
            val leave = ease((ms - end + 205) / 325f)
            val lift = ease((ms - p.hit + 230) / 380f)
            val opacity = enter * (1 - leave)
            val layer = canvas.save()
            canvas.translate(p.sweep * 225f * (1 - enter), 75f * (1 - enter) - 212f * leave)
            canvas.rotate(p.sweep * (-9f * (1 - enter) + 6f * leave))
            glow.shader = halos.getValue(p.accent)
            glow.alpha = (opacity * (28 + 15 * pulse)).toInt()
            canvas.drawCircle(0f, 0f, 520f, glow)
            if (p.lead.isNotEmpty()) {
                val big = min(2.25f, 820f / p.leadWidth)
                val small = min(.65f, 490f / p.leadWidth)
                val size = big + (small - big) * lift
                val lead = canvas.save()
                canvas.translate(-p.sweep * 68f * lift, (if (p.word.length <= 4) -140f else -105f) * lift)
                canvas.scale(size, size)
                ink.color = Color.WHITE
                var cursor = -p.leadWidth / 2
                for (k in p.parts.indices) {
                    val onset = p.start + k * (p.hit - p.start) / p.parts.size
                    val arrive = ease((ms - onset + 105) / 210f)
                    ink.alpha = (255 * opacity * arrive).toInt()
                    canvas.drawText(p.parts[k], cursor, 36f + 28 * (1 - arrive), ink)
                    cursor += p.partWidths[k] + 24f
                }
                canvas.restoreToCount(lead)
            }
            val title = p.word == "TITANIUM"
            val size = min(2.52f, 831 / p.width) * (1 + pulse * if (title) .052f else .025f)
            canvas.translate(0f, if (p.lead.isEmpty()) 0f else 37f)
            canvas.scale(size, size)
            var x = -p.width / 2
            for (j in p.word.indices) {
                val u = j.toFloat() / p.word.lastIndex
                val age = ms - p.hit - u * if (title) 340 else 165
                val reveal = ease((age + 140) / 315f)
                val crest = sin(PI * ease((age + 120) / 510f)).toFloat()
                val wave = sin(PI * (u * 1.5 - (ms - p.hit) / BEAT * .62)).toFloat()
                val width = p.advances[j]
                val glyph = canvas.save()
                val descent = if (p.word == "DOWN") 15f * ease(age / 430f) else 0f
                canvas.translate(x + width / 2, descent + 38f * (1 - reveal) +
                    wave * (if (title) 12f else 6f) - 9 * crest)
                canvas.rotate(p.sweep * (wave * 4 - 13 * (1 - reveal)))
                canvas.scale(.78f + .22f * reveal, .56f + .44f * reveal + .21f * crest)
                ink.color = Color.rgb(
                    mix(p.accent shr 16, PAPER shr 16, crest),
                    mix(p.accent shr 8, PAPER shr 8, crest),
                    mix(p.accent, PAPER, crest)
                )
                ink.alpha = (255 * opacity * reveal).toInt()
                canvas.drawText(p.word, j, j + 1, -width / 2, 36f, ink)
                canvas.restoreToCount(glyph)
                x += width
            }
            canvas.restoreToCount(layer)
        }
        canvas.restoreToCount(saved)
    }

    private fun mix(a: Int, b: Int, amount: Float) =
        ((a and 255) * (1 - amount) + (b and 255) * amount).toInt()
}
