package com.carlyrics.car

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import android.view.Surface
import androidx.car.app.SurfaceContainer
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import com.carlyrics.lyrics.LyricLine
import com.carlyrics.lyrics.LyricsState
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitaniumFlowTest {
    private val original = TrackInfo(
        "Titanium (feat. Sia)", "David Guetta", null, 245134L,
        playbackPositionMillis = 68130L, playbackSpeed = 0f, playbackUpdatedAtElapsedMillis = 0L
    )

    private val catalog by lazy {
        val app: Application = RuntimeEnvironment.getApplication()
        AnimationCatalog(app.assets)
    }
    private val titanium by lazy { catalog.songs.single { it.id == "titanium" } }
    private val animation by lazy { requireNotNull(catalog.rendererFor(titanium)) }

    @Test fun demoAndLiveShareLegacyCalibrationAndReset() {
        val app: Application = RuntimeEnvironment.getApplication()
        val offsets = CarLyricOffsets(app)
        offsets.adjust(original, null, 300L)
        assertEquals(300L, offsets.read(original, titanium))
        assertEquals(300L, offsets.read(null, titanium))
        offsets.reset(titanium)
        assertEquals(0L, offsets.read(original, titanium))
    }

    @Test fun everyBundledSongIsDiscoverableAndSeekable() {
        val app: Application = RuntimeEnvironment.getApplication()
        assertEquals(app.assets.list("animations")!!.map { it.substringBefore('/') }.toSet(), catalog.songs.map { it.id }.toSet())
        assertTrue(catalog.songs.isNotEmpty())
        val image = Bitmap.createBitmap(800, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val area = Rect(0, 0, 800, 360)
        for (song in catalog.songs + catalog.songs.reversed()) {
            val track = original.copy(title = song.title, artist = song.artist, durationMillis = song.duration)
            assertSame(song, catalog.match(track))
            val renderer = requireNotNull(catalog.rendererFor(song))
            assertSame(song, renderer.score.song)
            assertSame(renderer, catalog.rendererFor(catalog.match(track)))
            assertNull(catalog.match(track.copy(durationMillis = null)))
            assertNull(song.positionFor(track.copy(playbackPositionMillis = song.duration), 0))
            val lines = renderer.score.lines
            for (ms in listOf(0L, lines.first().start.toLong(), song.duration - 1, song.duration / 2)) {
                image.eraseColor(LyricFlow.PAPER)
                renderer.draw(canvas, area, ms)
            }
        }
        image.recycle()
    }

    @Test fun excludesOtherRecordings() {
        assertTrue(titanium.matches(original))
        assertTrue(titanium.matches(original.copy(title = "TITANIUM", artist = "David Guetta, Sia")))
        assertTrue(titanium.matches(original.copy(title = "Titanium [ft. Sia] - Lossless")))
        assertFalse(titanium.matches(original.copy(title = "Titanium (feat. Sia) - Live")))
        assertFalse(titanium.matches(original.copy(title = "Titanium Acoustic")))
        assertFalse(titanium.matches(original.copy(title = "Titanium 2")))
        assertFalse(titanium.matches(original.copy(durationMillis = 210000L)))
        assertFalse(titanium.matches(original.copy(title = "Titanium (Remix)")))
        assertFalse(titanium.matches(original.copy(artist = "Other")))
        assertFalse(titanium.matches(original.copy(durationMillis = null)))
    }

    @Test fun matchedRecordingsAccountForKnownLeadingSilenceOnly() {
        val house = catalog.songs.single { it.id == "rosa-walton-your-house" }
        val track = original.copy(title = house.title, artist = "Rosa Walton, Hallie Coggins",
            durationMillis = 246670L, playbackPositionMillis = 61452L)
        assertSame(house, catalog.match(track))
        assertSame(house, catalog.match(track.copy(artist = "Rosa Walton")))
        assertNull(catalog.match(track.copy(title = house.title + " (Remix)")))
        assertEquals(61680L, house.positionFor(track, 0L))
        assertEquals(61452L, house.positionFor(track.copy(durationMillis = house.duration), 0L))
        val shorter = original.copy(durationMillis = 244620L, playbackPositionMillis = 76255L)
        assertEquals(76769L, titanium.positionFor(shorter, 0L))
        assertEquals(76255L, titanium.positionFor(shorter.copy(durationMillis = 244000L), 0L))
        assertNull(titanium.positionFor(shorter.copy(playbackPositionMillis = 244620L), 0L))
    }

    @Test fun sparkExpandsAndReturnsAtEveryMarkedDrop() {
        val area = Rect(0, 0, 1000, 510)
        val image = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        for (song in listOf(titanium, catalog.songs.single { it.id == "rosa-walton-your-house" })) {
            val flow = requireNotNull(catalog.rendererFor(song))
            val drop = requireNotNull(song.spark)
            assertEquals(3, drop.windows.size)
            fun frame(ms: Int) {
                image.eraseColor(LyricFlow.PAPER)
                flow.draw(canvas, area, ms.toLong())
            }
            for (window in drop.windows) {
                frame(window.first)
                assertEquals(LyricFlow.PAPER, image.getPixel(80, 0))
                frame(window.first + 100)
                val burst = image.copy(image.config!!, false)
                // Halfway through the sweep the center has changed and the corners have not.
                assertEquals(drop.fill, image.getPixel(500, 170))
                assertEquals(LyricFlow.PAPER, image.getPixel(80, 0))
                frame(window.first + 500)
                assertEquals(drop.fill, image.getPixel(80, 0))
                frame(window.last - 100)
                assertEquals(drop.fill, image.getPixel(500, 170))
                assertEquals(LyricFlow.PAPER, image.getPixel(80, 0))
                frame(window.last + 1)
                assertEquals(LyricFlow.PAPER, image.getPixel(80, 0))
                frame(window.first + 100)
                assertTrue(burst.sameAs(image))
                burst.recycle()
            }
        }
        image.recycle()
    }

    @Test fun automaticSelectionUsesTheMediaClock() {
        fun position(track: TrackInfo?) = titanium.positionFor(track, 1000L)
        assertNull(position(null))
        assertNull(position(original.copy(playbackPositionMillis = null)))
        assertNull(position(original.copy(playbackPositionMillis = -1L)))
        assertNull(position(original.copy(playbackPositionMillis = titanium.duration)))
        assertNull(position(original.copy(durationMillis = 244000L, playbackPositionMillis = 244000L)))
        assertEquals(0L, position(original.copy(playbackPositionMillis = 0L)))
        assertEquals(68130L, position(original.copy(playbackSpeed = 1f)))
        assertEquals(69130L, position(original.copy(isPlaying = true, playbackSpeed = 1f)))
    }

    @Test fun vocalTimingAndSyllables() {
        val lines = animation.score.lines
        assertTrue(lines.zipWithNext().all { (a, b) -> a.end <= b.start })
        assertTrue(lines.last().end < titanium.duration)
        for (line in lines) {
            assertTrue(line.words.zipWithNext().all { (a, b) -> a.end <= b.start })
            line.pan?.let { assertTrue(it.first >= line.start && it.last in it.first + 1..line.end) }
            for (word in line.words) {
                assertTrue(word.start < word.end)
                assertEquals(0f, word.cursor(word.start), 0f)
                assertEquals(word.text.length.toFloat(), word.cursor(word.end), 0f)
                var position = 0f
                for (t in word.start..word.end step 10) {
                    val next = word.cursor(t)
                    assertTrue(next >= position && next <= word.text.length)
                    position = next
                }
            }
        }
        val title = lines.flatMap { it.words }.first { it.text == "TITANIUM" }
        assertEquals(0xffff5667.toInt(), title.color)
        assertEquals(SongScore.ICE, SongScore.readPalette(null).getValue("ICE"))
        assertTrue(runCatching {
            SongScore.readPalette(org.json.JSONObject().put("ICE", "#123"))
        }.isFailure)
        assertEquals(4f, title.cursor(title.start + 1050), .001f)
    }

    @Test fun countInFollowsTheNextVocal() {
        val lines = animation.score.lines
        val hook = lines.last { it.start < 78000 }
        assertTrue(hook.end in 76700..76800)
        assertEquals("TITANIUM", hook.words.last().text)
        assertTrue(lines.flatMap { it.words }.any { it.text == "BULLETPROOF" })
        val verse = lines.first { it.start > 78000 }
        val gap = animation.breaks.gaps.single { it.start == hook.end }
        assertEquals(verse.start, gap.end)
        assertNull(gap.number(verse.start - 3001))
        for (n in 3 downTo 1) {
            val start = verse.start - n * 1000
            assertEquals(n, gap.number(start))
            assertEquals(n, gap.number(start + 999))
        }
        assertNull(gap.number(verse.start))
        assertNull(animation.breaks.gaps.last().number(244000))
    }

    @Test fun onlyGapsOfAtLeastEightSecondsShowTheSpectrum() {
        val short = SongBreaks.Gap(1000, 8999)
        assertFalse(short.hasSpectrum)
        assertNull(short.number(8000))
        assertTrue(SongBreaks.Gap(1000, 9000).hasSpectrum)
        assertEquals(
            listOf(0 to 16450, 76769 to 92860, 213912 to 226119, 230069 to 245134),
            animation.breaks.gaps.map { it.start to it.end }
        )
    }

    @Test fun shortBreakKeepsTheSungLineVisible() {
        val flow = animation
        val area = Rect(0, 0, 1000, 510)
        // The 4.589 s pause in the second drop should still hold the lyric.
        fun center(ms: Long): Bitmap {
            val image = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
            image.eraseColor(LyricFlow.PAPER)
            flow.draw(Canvas(image), area, ms)
            return Bitmap.createBitmap(image, 0, 180, area.width(), 150)
        }
        val held = center(154500)
        val blank = Bitmap.createBitmap(held.width, held.height, Bitmap.Config.ARGB_8888)
        blank.eraseColor(titanium.palette.getValue("ICE"))
        assertFalse(held.sameAs(blank))
        assertTrue(held.sameAs(center(155500)))
        assertTrue(held.sameAs(center(156500)))
        // The 12.207 s break in the third drop now has an animated ring.
        assertFalse(center(216000).sameAs(center(220000)))
    }

    @Test fun pausedClockSurvivesPeriodicRefreshWithStaleSpeed() {
        val paused = original.copy(playbackSpeed = 1f)
        val refresh = paused.estimatedPositionMillis(30_000L)
        assertEquals(68130L, refresh)
        val refreshed = paused.copy(playbackPositionMillis = refresh, playbackUpdatedAtElapsedMillis = 30_000L)
        assertEquals(68130L, titanium.positionFor(refreshed, 60_000L))
        assertEquals(69130L, refreshed.copy(isPlaying = true).estimatedPositionMillis(31_000L))
    }

    @Test fun creditsAndScrollingFillTheAvailableWidthAfterResize() {
        val flow = animation
        // Reuse the renderer to catch masks or measurements left over from a previous surface.
        for ((w, h) in listOf(800 to 396, 1440 to 540, 1280 to 480, 1248 to 444, 1024 to 380)) {
            val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            val pixels = IntArray(w * h)
            fun frame(ms: Long) {
                image.eraseColor(LyricFlow.PAPER)
                flow.draw(canvas, Rect(0, 0, w, h), ms)
                image.getPixels(pixels, 0, w, 0, 0, w, h)
            }
            fun visible(pixel: Int) = kotlin.math.abs(
                android.graphics.Color.red(pixel) - android.graphics.Color.red(pixels[0])
            ) > 52
            fun span(from: Float, to: Float): Float {
                var left = w
                var right = -1
                for (y in (h * from).toInt() until (h * to).toInt()) {
                    for (x in 0 until w) {
                        // Ignore the near-black last pixels of the feathered edge.
                        if (!visible(pixels[y * w + x])) continue
                        left = minOf(left, x)
                        right = maxOf(right, x)
                    }
                }
                return (right - left + 1).coerceAtLeast(0).toFloat() / w
            }
            frame(3000)
            assertTrue("Title too small at $w", span(0f, .41f) > .64f)
            assertTrue("Artist too small at $w", span(.57f, .79f) > .54f)
            frame(20500)
            assertTrue("Pan clipped inside $w", span(.34f, .66f) > .84f)
            frame(68130)
            assertTrue("Chorus too small at $w", span(.34f, .66f) > .79f)
            frame(78000)
            // A circular spectrum scales with height, even on ultrawide hosts.
            val diameter = span(0f, 1f) * w
            val lit = pixels.indices.filter { visible(pixels[it]) }
            val height = (lit.last() - lit.first()) / w
            assertTrue("Ring width at $w", diameter in h * .45f..h * .98f)
            assertTrue("Ring height at $w", height.toFloat() in h * .45f..h * .99f)
            assertTrue("Ring center at $w", pixels[h / 2 * w + w / 2] == titanium.palette.getValue("ICE"))
            image.recycle()
        }
    }

    @Test fun wideCarLayouts() {
        LyricsDisplaySettings.reset()
        LyricsDisplaySettings.setMeasuredSurfaceSize(1024, 576)
        assertFalse(LyricsDisplaySettings.shouldShowMediaControls())
        val host = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        LyricsScreen(host, android.os.Handler(Looper.getMainLooper())).onGetTemplate()
        val callback = host.getCarService(TestAppManager::class.java).surfaceCallback as LyricsSurfaceCallback
        for ((width, height, area) in listOf(
            Triple(1440, 540, Rect(0, 0, 1440, 540)),
            Triple(800, 360, Rect(0, 0, 800, 360)),
            Triple(1920, 720, Rect(80, 0, 1920, 640)),
            Triple(1280, 480, Rect(0, 0, 1280, 480)),
            Triple(1440, 540, Rect(96, 24, 1344, 468))
        )) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val target = Canvas(bitmap)
            val texture = SurfaceTexture(0)
            val surface = object : Surface(texture) {
                override fun lockCanvas(dirty: Rect?) = target
                override fun unlockCanvasAndPost(canvas: Canvas) = Unit
            }
            val container = SurfaceContainer(surface, width, height, 160)
            try {
                callback.onSurfaceAvailable(container)
                callback.onStableAreaChanged(area)
                callback.onVisibleAreaChanged(Rect(0, 0, width, height))
                assertTrue(LyricsDisplaySettings.shouldShowMediaControls())
                val pixels = IntArray(width * height)
                for (ms in listOf(3000L, 15800L, 20500L, 68130L, 78000L, 92000L, 220000L, 240000L)) {
                    MediaState.set(original.copy(playbackPositionMillis = ms, lyricsSavedOnDevice = true))
                    shadowOf(Looper.getMainLooper()).idle()
                    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                    var content = 0
                    var rightmost = 0
                    var controls = 0
                    val rail = 8 + (area.height() * .155f).toInt() + 3
                    var footer = 0
                    if (area.top > 0) {
                        val topColor = when (ms) {
                            78000L, 220000L -> titanium.palette.getValue("ICE")
                            else -> LyricFlow.PAPER
                        }
                        for (y in 0 until area.top) for (x in area.left until area.right) {
                            assertEquals(topColor, pixels[y * width + x])
                        }
                    }
                    for (i in pixels.indices) {
                        if (pixels[i] == LyricFlow.PAPER) continue
                        val x = i % width
                        val y = i / width
                        if (y < area.top && x in area.left until area.right) continue
                        assertTrue("Overflow at $x,$y at $ms", area.contains(x, y))
                        when {
                            y > area.bottom - 15 -> Unit // progress
                            y > area.bottom - 70 -> footer++
                            x >= area.right - rail -> controls++
                            else -> {
                                content++
                                rightmost = maxOf(rightmost, x - area.left)
                            }
                        }
                    }
                    assertTrue("Empty lyrics at $ms", content > 1000)
                    if (ms == 20500L) {
                        assertTrue("Right edge unused at $ms", rightmost > (area.width() - rail) * .90f)
                    }
                    assertTrue("Missing media controls at $ms", controls > 500)
                    if (ms == 68130L) assertTrue("Missing footer", footer > 500)
                    System.getenv("FLOW_FRAMES")?.let { directory ->
                        val file = java.io.File(directory, "${area.width()}x${area.height()}-$ms.png")
                        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
            } finally {
                callback.onSurfaceDestroyed(container)
                MediaState.set(null)
                LyricsDisplaySettings.reset()
                surface.release()
                texture.release()
                bitmap.recycle()
            }
        }
    }

    @Test fun timingButtonsAdjustOnlyTheCurrentSongAcrossReconnects() {
        val host = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        val image = Bitmap.createBitmap(800, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val texture = SurfaceTexture(0)
        val surface = object : Surface(texture) {
            override fun lockCanvas(dirty: Rect?) = canvas
            override fun unlockCanvasAndPost(canvas: Canvas) = Unit
        }
        val container = SurfaceContainer(surface, 800, 360, 160)
        val looper = shadowOf(Looper.getMainLooper())
        var callback = LyricsSurfaceCallback(host, android.os.Handler(Looper.getMainLooper()))
        // Compare within a steady color field so the wipe itself cannot recolor the bar.
        val paused = original.copy(playbackPositionMillis = 78000L)
        val other = paused.copy(title = "Test track", playbackPositionMillis = 950L,
            lyrics = LyricsState.Found(listOf(LyricLine(0L, "First"), LyricLine(1000L, "Second")), synced = true))
        fun select(track: TrackInfo) {
            MediaState.set(track)
            looper.idle()
        }
        fun panel() = Bitmap.createBitmap(image, 80, 0, 640, 290)
        fun progress() = Bitmap.createBitmap(image, 0, 345, 800, 15)
        fun reveal() = callback.onClick(788f, 351f)
        fun earlier() = callback.onClick(768f, 320f)
        fun later() = callback.onClick(648f, 320f)
        try {
            LyricsDisplaySettings.setMediaControlsEnabled(true)
            callback.onSurfaceAvailable(container)
            select(paused.copy(playbackPositionMillis = 78100L))
            val reference = panel()
            select(paused)
            earlier() // The initial tap only opens the controls.
            assertEquals(0L, CarLyricOffsets(host).read(paused, catalog.match(paused)))
            val bar = progress()
            val unadjusted = panel()
            assertFalse(reference.sameAs(unadjusted))
            val phone = CarLyricOffsets(host)
            phone.adjust(null, titanium, 100L)
            looper.idle()
            assertTrue(reference.sameAs(panel()))
            phone.reset(titanium)
            looper.idle()
            assertTrue(unadjusted.sameAs(panel()))
            earlier()
            assertTrue(reference.sameAs(panel()))
            assertTrue(bar.sameAs(progress()))
            assertEquals(paused, MediaState.current)
            earlier()
            assertEquals(200L, CarLyricOffsets(host).read(paused, catalog.match(paused)))
            later()
            assertEquals(100L, CarLyricOffsets(host).read(paused, catalog.match(paused)))

            select(other)
            reveal()
            val first = panel()
            assertEquals(0L, CarLyricOffsets(host).read(other))
            earlier()
            assertFalse(first.sameAs(panel()))
            later()
            assertTrue(first.sameAs(panel()))
            later()
            assertEquals(-100L, CarLyricOffsets(host).read(other))

            callback.onSurfaceDestroyed(container)
            callback = LyricsSurfaceCallback(host, android.os.Handler(Looper.getMainLooper()))
            callback.onSurfaceAvailable(container)
            select(paused)
            assertTrue(reference.sameAs(panel()))
            val hidden = image.copy(image.config!!, false)
            reveal()
            assertFalse(hidden.sameAs(image))
            looper.idleFor(5100L, TimeUnit.MILLISECONDS)
            assertTrue(hidden.sameAs(image))
            reveal()
            callback.onClick(762f, 180f) // Right-side play button dismisses timing.
            assertTrue(hidden.sameAs(image))
            hidden.recycle()
            reveal()
            System.getenv("FLOW_FRAMES")?.let { directory ->
                select(original)
                java.io.File(directory, "timing.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                select(paused)
            }
            LyricsDisplaySettings.setMediaControlsEnabled(false)
            looper.idle()
            earlier()
            assertEquals(200L, CarLyricOffsets(host).read(paused, catalog.match(paused)))
            later()
            LyricsDisplaySettings.setMediaControlsEnabled(true)
            looper.idle()
            later()
            assertTrue(unadjusted.sameAs(panel()))
            assertEquals(0L, CarLyricOffsets(host).read(paused, catalog.match(paused)))
            assertEquals(-100L, CarLyricOffsets(host).read(other))
            select(other)
            reveal()
            earlier()
        } finally {
            callback.onSurfaceDestroyed(container)
            MediaState.set(null)
            LyricsDisplaySettings.reset()
            surface.release()
            texture.release()
            image.recycle()
        }
    }

    @Test fun renderOnCarHost() {
        val host = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        LyricsScreen(host, android.os.Handler(Looper.getMainLooper())).onGetTemplate()
        val callback = host.getCarService(TestAppManager::class.java).surfaceCallback as LyricsSurfaceCallback
        val bitmap = Bitmap.createBitmap(1024, 576, Bitmap.Config.ARGB_8888)
        val target = Canvas(bitmap)
        val texture = SurfaceTexture(0)
        val surface = object : Surface(texture) {
            override fun lockCanvas(dirty: Rect?) = target
            override fun unlockCanvasAndPost(canvas: Canvas) = Unit
        }
        val container = SurfaceContainer(surface, bitmap.width, bitmap.height, 160)
        fun seek(ms: Long) {
            MediaState.set(original.copy(playbackPositionMillis = ms))
            shadowOf(Looper.getMainLooper()).idle()
        }
        try {
            callback.onSurfaceAvailable(container)
            val looper = shadowOf(Looper.getMainLooper())
            val other = original.copy(title = "Another song",
                lyrics = LyricsState.Found(listOf(LyricLine(0L, "Ordinary lyrics")), synced = true))
            MediaState.set(other)
            looper.idle()
            val normal = bitmap.copy(bitmap.config!!, false)

            // No menu click. The new song takes over even before LRCLIB responds.
            MediaState.set(original.copy(isPlaying = true, playbackSpeed = 1f,
                playbackPositionMillis = 0L, playbackUpdatedAtElapsedMillis = SystemClock.elapsedRealtime()))
            looper.idle()
            assertEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            fun panel(source: Bitmap) = Bitmap.createBitmap(source, 0, 0, source.width, 480)
            val opening = panel(bitmap)
            looper.idleFor(450, TimeUnit.MILLISECONDS)
            assertFalse(opening.sameAs(panel(bitmap)))
            seek(68130)
            val chorus = bitmap.copy(bitmap.config!!, false)
            assertFalse(chorus.sameAs(normal))
            LyricsDisplaySettings.setMediaControlsEnabled(true)
            looper.idle()
            assertFalse(chorus.sameAs(bitmap))
            assertEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            LyricsDisplaySettings.setMediaControlsEnabled(false)
            looper.idle()
            assertTrue(chorus.sameAs(bitmap))
            MediaState.set(original.copy(lyrics = other.lyrics))
            looper.idle()
            assertTrue(chorus.sameAs(bitmap))
            MediaState.set(other)
            looper.idle()
            assertTrue(normal.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))
            seek(54900)
            assertFalse(chorus.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            MediaState.set(original.copy(isPlaying = true, playbackSpeed = 1f,
                playbackUpdatedAtElapsedMillis = SystemClock.elapsedRealtime()))
            looper.idleFor(150, TimeUnit.MILLISECONDS)
            assertFalse(chorus.sameAs(bitmap))
            seek(68130)
            looper.idleFor(150, TimeUnit.MILLISECONDS)
            assertTrue(chorus.sameAs(bitmap))

            // Color continues across the held vowel without shifting the glyphs.
            seek(65000)
            val early = bitmap.copy(bitmap.config!!, false)
            seek(65630)
            assertFalse(panel(early).sameAs(panel(bitmap)))
            seek(65000)
            assertTrue(early.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            // The spectrum uses media time, including across a seek into the count-in.
            seek(78000)
            val spectrum = bitmap.copy(bitmap.config!!, false)
            seek(78200)
            assertFalse(panel(spectrum).sameAs(panel(bitmap)))
            seek(92000)
            assertFalse(panel(spectrum).sameAs(panel(bitmap)))
            seek(78000)
            assertTrue(spectrum.sameAs(bitmap))
            spectrum.recycle()
            seek(68130)

            // A pause longer than the whole song does not disable the renderer.
            looper.idleFor(360, TimeUnit.SECONDS)
            seek(180000)
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            // The same chorus repeats above the advancing progress bar.
            seek(144320)
            assertTrue(panel(chorus).sameAs(panel(bitmap)))
            assertFalse(chorus.sameAs(bitmap))
            for (ms in listOf(0L, 15800L, 91400L, 172400L, 230000L, 244000L)) {
                seek(ms)
                val frame = bitmap.copy(bitmap.config!!, false)
                seek(68130)
                assertTrue(chorus.sameAs(bitmap))
                assertFalse(frame.sameAs(bitmap))
                seek(ms)
                assertTrue(frame.sameAs(bitmap))
                frame.recycle()
            }
            // Exercise switching on the same actual callback, including equal media positions.
            for (song in catalog.songs.filter { it != titanium }) {
                val alternate = original.copy(title = song.title, artist = song.artist,
                    durationMillis = song.duration, playbackPositionMillis = minOf(song.duration / 2, 68130L))
                MediaState.set(alternate)
                looper.idle()
                if (song.id == "rosa-walton-your-house") {
                    assertEquals(song.palette.getValue("SUN"), bitmap.getPixel(bitmap.width / 2, 0))
                }
                assertFalse(chorus.sameAs(bitmap))
                seek(68130)
                assertTrue(chorus.sameAs(bitmap))
            }
            seek(titanium.duration)
            assertNotEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))
            callback.onClick(512f, 288f)
            assertTrue(chorus.sameAs(bitmap))
            LyricsDisplaySettings.setAnimatedLyricsEnabled(false)
            looper.idle()
            assertNotEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            LyricsDisplaySettings.setAnimatedLyricsEnabled(true)
            looper.idle()
            assertTrue(chorus.sameAs(bitmap))
            callback.onSurfaceDestroyed(container)
            callback.onSurfaceAvailable(container)
            assertTrue(chorus.sameAs(bitmap))
            MediaState.set(original.copy(playbackPositionMillis = null))
            looper.idle()
            assertNotEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))
            val married = original.copy(title = "Married Next Year", artist = "Rod Wave",
                durationMillis = 190720L, playbackPositionMillis = 0L)
            MediaState.set(married)
            looper.idle()
            assertNotEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            val prompt = bitmap.copy(bitmap.config!!, false)
            callback.onClick(512f, 240f)
            // Simulate the player's position update after seekToAndPlay.
            MediaState.set(married.copy(playbackPositionMillis = 147000L))
            looper.idle()
            assertEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            MediaState.set(married.copy(playbackPositionMillis = 148000L))
            looper.idle()
            assertEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
            seek(68130)
            MediaState.set(married)
            looper.idle()
            assertTrue(prompt.sameAs(bitmap))
            prompt.recycle()
            MediaState.set(null)
            looper.idle()
            assertNotEquals(LyricFlow.PAPER, bitmap.getPixel(0, 0))
        } finally {
            callback.onSurfaceDestroyed(container)
            MediaState.set(null)
            LyricsDisplaySettings.setAnimatedLyricsEnabled(true)
            LyricsDisplaySettings.reset()
            surface.release()
            texture.release()
        }
    }
}
