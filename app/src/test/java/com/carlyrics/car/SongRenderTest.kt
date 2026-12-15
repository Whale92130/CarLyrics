package com.carlyrics.car

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.car.app.SurfaceContainer
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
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
        val catalog = AnimationCatalog(host.assets)
        val output = System.getenv("FLOW_VIDEO")
        val selected = System.getenv("FLOW_SONG")
        if (output != null) require(!selected.isNullOrEmpty()) { "Set FLOW_SONG to a catalog ID" }
        val songs = if (selected == null) catalog.songs else listOf(catalog.songs.single { it.id == selected })
        check(songs.isNotEmpty())
        LyricsScreen(host).onGetTemplate()
        val callback = host.getCarService(TestAppManager::class.java).surfaceCallback as LyricsSurfaceCallback
        val dimensions = if (output != null) listOf(Triple(1024, 576, Rect(0, 0, 1024, 576))) else listOf(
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
                    val score = requireNotNull(catalog.rendererFor(song)).score
                    fun seek(ms: Long) {
                        MediaState.set(track.copy(playbackPositionMillis = ms))
                        looper.idle()
                        val spark = song.spark
                        val window = spark?.windows?.firstOrNull { ms.toInt() in it }
                        // Sample above the lyrics, clear of controls and feathered edges.
                        val pixel = bitmap.getPixel(area.right - area.width() / 12, area.top)
                        if (window == null) assertEquals(LyricFlow.PAPER, pixel)
                        else if (ms in (window.first + 460)..(window.last - 640)) {
                            assertEquals(spark.fill, pixel)
                        }
                    }
                    if (output != null) {
                        exportVideo(bitmap, output, song.duration, ::seek)
                        continue
                    }
                    val samples = listOf(score.lines.first(), score.lines[score.lines.size / 2], score.lines.last())
                    val times = samples.map { it.start + (it.end - it.start) / 2 } +
                        listOf(minOf(3000, score.lines.first().start / 2), song.duration.toInt() - 1)
                    val drops = song.spark?.windows.orEmpty().flatMap {
                        listOf(it.first, it.first + 100, it.first + 1500, (it.first + it.last) / 2,
                            it.last - 160, it.last + 1)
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
