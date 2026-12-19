package com.carlyrics.car

import android.content.res.AssetManager
import android.util.Log
import com.carlyrics.media.TrackInfo
import org.json.JSONObject

/** Only metadata is read when the catalog opens. Each screen owns a bounded cache of renderers. */
internal class AnimationCatalog(private val assets: AssetManager) {
    // Asset managers may return child directories or relative file paths inside them.
    private val ids = assets.list("animations").orEmpty().map { it.substringBefore('/') }.toSortedSet()
    val songs = ids.mapNotNull { id ->
        try {
            val json = assets.open("animations/$id/track.json").bufferedReader().use { it.readText() }
            AnimatedSong(id, JSONObject(json))
        } catch (e: Exception) {
            Log.w("AnimationCatalog", "Skipping invalid animation $id", e)
            null
        }
    }

    private var previous: TrackInfo? = null
    private var selection: AnimatedSong? = null
    private val renderers = object : LinkedHashMap<AnimatedSong, LyricFlow?>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AnimatedSong, LyricFlow?>) = size > 3
    }

    fun match(track: TrackInfo?): AnimatedSong? {
        if (track == null) return null
        if (track !== previous) {
            // Ambiguous versions use ordinary lyrics.
            selection = songs.singleOrNull { it.matches(track) }
            previous = track
        }
        return selection
    }

    fun rendererFor(song: AnimatedSong?): LyricFlow? {
        if (song == null) return null
        if (!renderers.containsKey(song)) {
            renderers[song] = try {
                LyricFlow(assets, SongScore.load(assets, song))
            } catch (e: Exception) {
                Log.w("AnimationCatalog", "Cannot load animation " + song.id, e)
                null
            }
        }
        return renderers[song]
    }
}

internal class AnimatedSong(val id: String, json: JSONObject) {
    val offsetKey = "animation:$id"
    val title = json.getString("title")
    val artist = json.getString("artist")
    val duration = json.getLong("duration_ms")
    val palette = SongScore.readPalette(json.optJSONObject("palette"))
    val spark = json.optJSONObject("spark")?.let { Spark(it, palette, duration) }
    private val trimmedDuration = json.optLong("trimmed_duration_ms", 0)
    private val minDuration = json.optLong("min_duration_ms", (duration - 2000).coerceAtLeast(1))
    private val maxDuration = json.optLong("max_duration_ms", duration + 2000)

    private fun JSONObject.names(display: String, key: String): Set<String> = buildSet {
        add(normalize(display))
        optJSONArray(key)?.let { aliases ->
            for (i in 0 until aliases.length()) add(normalize(aliases.getString(i)))
        }
    }

    private val titles = json.names(title, "title_aliases")
    private val artists = json.names(artist, "artist_aliases")

    init {
        require(id.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")) && id == json.getString("id"))
        require(title.isNotBlank() && artist.isNotBlank() && "" !in artists && "" !in titles)
        require(duration in 1L..Int.MAX_VALUE.toLong() && duration in minDuration..maxDuration)
        require(trimmedDuration == 0L || trimmedDuration in minDuration until duration)
        require(json.getString("levels") == "$id.levels")
        require(json.getInt("bands") == BANDS && json.getInt("frame_ms") == SAMPLE_MS)
    }

    fun matches(track: TrackInfo): Boolean {
        val durationMs = track.durationMillis ?: return false
        val credit = track.artist ?: return false
        return durationMs in minDuration..maxDuration &&
            normalize(track.title) in titles && normalize(credit) in artists
    }

    // Resolve metadata once per track snapshot. Only the clock advances between frames.
    fun positionFor(track: TrackInfo?, now: Long): Long? {
        val end = track?.durationMillis ?: return null
        if ((track.playbackPositionMillis ?: -1L) < 0L) return null
        val position = track.estimatedPositionMillis(now)?.takeIf { it in 0L until end } ?: return null
        // Only the verified shorter master omits this much leading silence.
        val offset = if (end == trimmedDuration) duration - end else 0L
        return (position + offset).takeIf { it < duration }
    }

    companion object {
        const val BANDS = 19
        const val SAMPLE_MS = 40
        private val lossless = Regex("""(?:\s*[-|/.•·]\s*|\s+)\(?lossless\)?$""")
        private val feature = Regex("""\b(?:ft|feat|featuring)\b\.?""")
        private val separators = Regex("""[\s()\[\],;·•&–—-]+""")
        private fun normalize(value: String) = value.trim().lowercase()
            .replace(lossless, "").replace(feature, "feat").replace(separators, " ").trim()
    }
}
