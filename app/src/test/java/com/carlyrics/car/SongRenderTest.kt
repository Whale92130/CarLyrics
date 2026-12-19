package com.carlyrics.car

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.car.app.SurfaceContainer
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import com.carlyrics.media.SpecialTracks
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class SongRenderTest {
    @Test fun renderOnCarHost() {
        val host = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        LyricsDisplaySettings.initialize(host)
        LyricsDisplaySettings.setHighFrameRateEnabled(System.getenv("FLOW_FPS") == "60")
        val catalog = AnimationCatalog(host.assets)
        val output = System.getenv("FLOW_VIDEO")
        val selected = System.getenv("FLOW_SONG")
        if (output != null) require(!selected.isNullOrEmpty()) { "Set FLOW_SONG to a catalog ID" }
        val songs = if (selected == null) catalog.songs else listOf(catalog.songs.single { it.id == selected })
        check(songs.isNotEmpty())
        LyricsScreen(host, android.os.Handler(Looper.getMainLooper())).onGetTemplate()
        val callback = host.getCarService(TestAppManager::class.java).surfaceCallback as LyricsSurfaceCallback
        val videoHeight = (System.getenv("FLOW_HEIGHT") ?: "576").toInt()
        require(videoHeight == 576 || videoHeight == 1080)
        val videoWidth = videoHeight * 16 / 9
        val dimensions = if (output != null) listOf(
            Triple(videoWidth, videoHeight, Rect(0, 0, videoWidth, videoHeight))
        ) else listOf(
            Triple(800, 360, Rect(0, 0, 800, 360)),
            Triple(1440, 540, Rect(0, 0, 1440, 540)),
            Triple(1280, 480, Rect(0, 0, 1280, 480)),
            Triple(1440, 540, Rect(96, 24, 1344, 468))
        )
        val looper = shadowOf(Looper.getMainLooper())
        LyricsDisplaySettings.reset()
        for ((width, height, area) in dimensions) {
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
                for (song in songs) {
                    val track = TrackInfo(song.title, song.artist, null, song.duration,
                        playbackPositionMillis = 0L, playbackSpeed = 0f, playbackUpdatedAtElapsedMillis = 0L)
                    check(catalog.match(track) === song)
                    if (SpecialTracks.isMarriedNextYear(track)) {
                        MediaState.set(track)
                        looper.idle()
                        callback.onClick(area.exactCenterX(), area.top + area.height() * .42f)
                        looper.idle()
                    }
                    val score = requireNotNull(catalog.rendererFor(song)).score
                    fun seek(ms: Long) {
                        MediaState.set(track.copy(playbackPositionMillis = ms))
                        looper.idle()
                        val spark = song.spark
                        val window = spark?.windows?.firstOrNull { ms.toInt() in it }
                        val progressX = area.left + area.width() / 12
                        if (window == null) {
                            assertEquals(LyricFlow.PAPER, bitmap.getPixel(area.left, area.bottom - 1))
                            if (ms > song.duration / 10) {
                                assertEquals(Color.WHITE, bitmap.getPixel(progressX, area.bottom - 7))
                            }
                        } else if (ms in (window.first + 460)..(window.last - 640)) {
                            // Include the control column and both corners below the progress bar.
                            for (x in listOf(area.left, area.right - 1)) {
                                for (y in listOf(area.top, area.bottom - 1)) {
                                    val pixel = bitmap.getPixel(x, y)
                                    for (shift in 0..16 step 8) {
                                        // Feathered edges can round a channel by one.
                                        val delta = ((pixel shr shift) and 255) - ((spark.fill shr shift) and 255)
                                        assertTrue("Unfilled corner at $x,$y, $ms ms", kotlin.math.abs(delta) <= 1)
                                    }
                                }
                            }
                            if (ms > song.duration / 10) {
                                assertEquals(Color.BLACK, bitmap.getPixel(progressX, area.bottom - 7))
                            }
                            if (output == null && score.showFooter(ms)) {
                                val footerHeight = area.height() / 8
                                val pixels = IntArray(area.width() * footerHeight)
                                bitmap.getPixels(pixels, 0, area.width(), area.left, area.bottom - 15 - footerHeight,
                                    area.width(), footerHeight)
                                assertTrue("Missing dark footer at $ms", pixels.count { it == Color.BLACK } > 100)
                            }
                        }
                    }
                    if (output != null) {
                        exportVideo(bitmap, output, song.duration, ::seek)
                        continue
                    }
                    if (song.id == "rosa-walton-your-house") {
                        // The progress indicator moves. The entire card above it must stay still.
                        fun card(ms: Long): Bitmap {
                            seek(ms)
                            return Bitmap.createBitmap(bitmap, area.left, area.top, area.width(), area.height() - 18)
                        }
                        val opening = card(300L)
                        for (ms in listOf(850L, 900L, 1000L, 1067L, 1100L)) {
                            val frame = card(ms)
                            assertTrue("Title moved at $ms on $area", opening.sameAs(frame))
                            frame.recycle()
                        }
                        opening.recycle()
                    }
                    val samples = listOf(score.lines.first(), score.lines[score.lines.size / 2], score.lines.last())
                    val times = samples.map { it.start + (it.end - it.start) / 2 } +
                        listOf(minOf(3000, score.lines.first().start / 2), song.duration.toInt() - 1)
                    val drops = song.spark?.windows.orEmpty().flatMap {
                        listOf(it.first, it.first + 100, it.first + 460, it.first + 1500,
                            (it.first + it.last) / 2, it.last - 640, it.last - 160, it.last + 1)
                    }
                    for (ms in (times + drops).distinct()) {
                        seek(ms.toLong())
                        System.getenv("FLOW_FRAMES")?.let { directory ->
                            val file = java.io.File(directory, "${song.id}-${area.width()}x${area.height()}-$ms.png")
                            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }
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

    // Optional offline capture. The host displays ARGB_8888 as BGRA bytes in native memory.
    private fun exportVideo(bitmap: Bitmap, output: String, duration: Long, seek: (Long) -> Unit) {
        val fps = (System.getenv("FLOW_FPS") ?: "30").toInt()
        require(fps == 30 || fps == 60)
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
                    if (ms >= duration) break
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
