package com.carlyrics.car

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

/** Vocal cues, credits and the matching recording's spectrum. Times are in milliseconds. */
internal class SongScore(val song: AnimatedSong, val lines: List<Line>, val levels: ByteArray) {
    fun showFooter(position: Long) = position in lines.first().start..lines.last().end

    companion object {
        const val WHITE = 0xFFF4F6FF.toInt()
        const val ICE = 0xFF93D7FF.toInt()
        private const val SUN = 0xFFFFCC87.toInt()
        private const val FIRE = 0xFFFF8966.toInt()
        private const val VIOLET = 0xFFCBBAFF.toInt()
        private const val ROSE = 0xFFFF9EAF.toInt()

        private val defaults = mapOf("WHITE" to WHITE, "ICE" to ICE, "SUN" to SUN,
            "FIRE" to FIRE, "VIOLET" to VIOLET, "ROSE" to ROSE)

        // Cue names are stable across songs. Older scores retain their original colors.
        fun readPalette(colors: JSONObject?): Map<String, Int> {
            if (colors == null) return defaults
            require(colors.keys().asSequence().all { it in defaults })
            return defaults.mapValues { (key, fallback) ->
                if (!colors.has(key)) fallback else {
                    val value = colors.getString(key)
                    require(value.matches(Regex("#[0-9a-fA-F]{6}")))
                    android.graphics.Color.parseColor(value)
                }
            }
        }

        fun load(assets: AssetManager, song: AnimatedSong): SongScore {
            val folder = "animations/" + song.id
            val cues = assets.open("$folder/lines.json").bufferedReader().use { JSONArray(it.readText()) }
            require(cues.length() > 0)
            var previous = 0
            val lines = List(cues.length()) { i ->
                val line = cues.getJSONObject(i)
                val items = line.getJSONArray("words")
                require(items.length() > 0)
                val words = List(items.length()) { j ->
                    val item = items.getJSONObject(j)
                    val text = item.getString("text")
                    val start = item.getInt("start")
                    val end = item.getInt("end")
                    require(text.isNotBlank() && previous <= start && start < end && end <= song.duration)
                    previous = end
                    val marks = item.optJSONArray("marks")
                    var letter = 0
                    var offset = 0
                    val timing = List(marks?.length() ?: 0) { k ->
                        val mark = requireNotNull(marks).getJSONArray(k)
                        val count = mark.getInt(0)
                        val ms = mark.getInt(1)
                        require(count > letter && count < text.codePointCount(0, text.length))
                        require(ms > offset && ms < end - start)
                        letter = count
                        offset = ms
                        Mark(text.offsetByCodePoints(0, count), ms)
                    }
                    Word(text, start, end, song.palette.getValue(item.optString("color", "WHITE")), timing)
                }
                val pan = line.optJSONArray("pan")?.let { it.getInt(0)..it.getInt(1) }
                if (pan != null) require(pan.first >= words.first().start &&
                    pan.last > pan.first && pan.last <= words.last().end)
                Line(words, pan)
            }
            val levels = assets.open("$folder/" + song.id + ".levels").use { it.readBytes() }
            // A recording rounded to an exact 40 ms boundary may have one final sample there.
            val minFrames = (song.duration - 1) / AnimatedSong.SAMPLE_MS + 1
            val maxFrames = song.duration / AnimatedSong.SAMPLE_MS + 1
            require(levels.size % AnimatedSong.BANDS == 0)
            require(levels.size.toLong() / AnimatedSong.BANDS in minFrames..maxFrames)
            return SongScore(song, lines, levels)
        }
    }

    // On held notes, the edge lingers on the vowel until the next syllable.
    data class Mark(val letters: Int, val offset: Int)
    data class Word(
        val text: String, val start: Int, val end: Int,
        val color: Int = WHITE, val marks: List<Mark> = emptyList()
    ) {
        // Returns a fractional character index. The painter converts this to a
        // distance using the font advances, without drawing separate glyphs.
        fun cursor(time: Int): Float {
            if (time <= start) return 0f
            if (time >= end) return text.length.toFloat()
            var from = 0
            var at = start
            for (mark in marks) {
                val next = start + mark.offset
                if (time < next) return from + (mark.letters - from) * (time - at).toFloat() / (next - at)
                from = mark.letters
                at = next
            }
            return from + (text.length - from) * (time - at).toFloat() / (end - at)
        }
    }

    data class Line(val words: List<Word>, val pan: IntRange? = null) {
        val start = words.first().start
        val end = words.last().end
    }
}
