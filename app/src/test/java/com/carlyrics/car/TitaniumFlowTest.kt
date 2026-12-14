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
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitaniumFlowTest {
    private val original = TrackInfo(
        "Titanium (feat. Sia)", "David Guetta", null, 245134L,
        playbackPositionMillis = 68130L, playbackSpeed = 0f, playbackUpdatedAtElapsedMillis = 0L
    )

    @Test fun excludesOtherRecordings() {
        assertTrue(TitaniumFlow.matches(original))
        assertFalse(TitaniumFlow.matches(original.copy(title = "Titanium (Remix)")))
        assertFalse(TitaniumFlow.matches(original.copy(artist = "Other")))
        assertFalse(TitaniumFlow.matches(original.copy(durationMillis = null)))
    }

    @Test fun vocalTimingAndSyllables() {
        val lines = TitaniumScore.lines
        assertTrue(lines.zipWithNext().all { (a, b) -> a.end <= b.start })
        assertTrue(lines.last().end < TitaniumFlow.END)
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
        assertTrue(title.glow)
        assertEquals(4f, title.cursor(title.start + 1050), .001f)
    }

    @Test fun countInFollowsTheNextVocal() {
        val lines = TitaniumScore.lines
        val hook = lines.last { it.start < 78000 }
        assertTrue(hook.end in 76700..76800)
        assertEquals("TITANIUM", hook.words.last().text)
        assertTrue(lines.flatMap { it.words }.any { it.text == "BULLETPROOF" })
        val verse = lines.first { it.start > 78000 }
        val gap = TitaniumBreaks.Gap(hook.end, verse.start)
        assertNull(gap.number(78000))
        assertEquals(3, gap.number(verse.start - 1300))
        assertEquals(2, gap.number(verse.start - 780))
        assertEquals(1, gap.number(verse.start - 320))
        assertNull(gap.number(verse.start))
        assertNull(TitaniumBreaks.Gap(lines.last().end, null).number(244000))
    }

    @Test fun renderOnCarHost() {
        val host = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        LyricsScreen(host).onGetTemplate()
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
            seek(68130)
            val normal = bitmap.copy(bitmap.config!!, false)
            callback.startPreview()
            val chorus = bitmap.copy(bitmap.config!!, false)
            assertFalse(chorus.sameAs(normal))
            seek(54900)
            assertFalse(chorus.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            val looper = shadowOf(Looper.getMainLooper())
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
            assertFalse(early.sameAs(bitmap))
            seek(65000)
            assertTrue(early.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            // The spectrum uses media time, including across a seek into the count-in.
            seek(78000)
            val spectrum = bitmap.copy(bitmap.config!!, false)
            seek(78200)
            assertFalse(spectrum.sameAs(bitmap))
            seek(92000)
            assertFalse(spectrum.sameAs(bitmap))
            seek(78000)
            assertTrue(spectrum.sameAs(bitmap))
            spectrum.recycle()
            seek(68130)

            // A paused preview must survive the old 90-second timeout.
            looper.idleFor(95, TimeUnit.SECONDS)
            seek(180000)
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

            // The second chorus repeats on the same beat grid.
            seek(144320)
            assertTrue(chorus.sameAs(bitmap))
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
            System.getenv("FLOW_VIDEO")?.let { exportVideo(bitmap, it, ::seek) }
            seek(TitaniumFlow.END)
            seek(68130)
            assertFalse(chorus.sameAs(bitmap))
            callback.startPreview()
            MediaState.set(original.copy(durationMillis = 244000L, playbackPositionMillis = 244000L))
            looper.idle()
            seek(68130)
            assertFalse(chorus.sameAs(bitmap))
            callback.startPreview()
            assertTrue(chorus.sameAs(bitmap))
            callback.onClick(512f, 288f)
            assertFalse(chorus.sameAs(bitmap))
        } finally {
            callback.onSurfaceDestroyed(container)
            MediaState.set(null)
            surface.release()
            texture.release()
        }
    }

    // Optional offline capture. The host displays ARGB_8888 as BGRA bytes in native memory.
    private fun exportVideo(bitmap: Bitmap, output: String, seek: (Long) -> Unit) {
        val fps = 30
        val encoder = ProcessBuilder(
            "ffmpeg", "-loglevel", "error", "-n", "-f", "rawvideo", "-pix_fmt", "bgra",
            "-s", "${bitmap.width}x${bitmap.height}", "-r", "$fps", "-i", "pipe:0",
            "-c:v", "libx264", "-threads", "2", "-preset", "veryfast", "-crf", "16",
            "-pix_fmt", "yuv420p", "-movflags", "+faststart", output
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val pixels = ByteBuffer.allocate(bitmap.byteCount)
            encoder.outputStream.use { stream ->
                var frame = 0
                while (true) {
                    val ms = frame++ * 1000L / fps
                    if (ms >= TitaniumFlow.END) break
                    seek(ms)
                    pixels.rewind()
                    bitmap.copyPixelsToBuffer(pixels)
                    stream.write(pixels.array())
                }
            }
            check(encoder.waitFor() == 0) { "Video export failed" }
        } finally {
            encoder.destroy()
        }
    }
}
