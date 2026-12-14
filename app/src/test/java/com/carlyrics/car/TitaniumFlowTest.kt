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

            // The whole composition holds still once FALL meets the line.
            seek(64810)
            val falling = bitmap.copy(bitmap.config!!, false)
            seek(64990)
            assertFalse(falling.sameAs(bitmap))
            val landed = bitmap.copy(bitmap.config!!, false)
            seek(65630)
            assertTrue(landed.sameAs(bitmap))
            seek(68130)
            assertTrue(chorus.sameAs(bitmap))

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
