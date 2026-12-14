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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitaniumFlowTest {
    private val original = TrackInfo(
        "Titanium (feat. Sia)", "David Guetta", null, 245040L,
        playbackPositionMillis = 67500L, playbackSpeed = 0f, playbackUpdatedAtElapsedMillis = 0L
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
            seek(67500)
            val normal = bitmap.copy(bitmap.config!!, false)
            callback.startPreview()
            val chorus = bitmap.copy(bitmap.config!!, false)
            assertFalse(chorus.sameAs(normal))
            seek(54900)
            assertFalse(chorus.sameAs(bitmap))
            seek(67500)
            assertTrue(chorus.sameAs(bitmap))

            val looper = shadowOf(Looper.getMainLooper())
            MediaState.set(original.copy(isPlaying = true, playbackSpeed = 1f,
                playbackUpdatedAtElapsedMillis = SystemClock.elapsedRealtime()))
            looper.idleFor(150, TimeUnit.MILLISECONDS)
            assertFalse(chorus.sameAs(bitmap))
            seek(67500)
            looper.idleFor(150, TimeUnit.MILLISECONDS)
            assertTrue(chorus.sameAs(bitmap))

            // The whole composition holds still once FALL meets the line.
            seek(64180)
            val falling = bitmap.copy(bitmap.config!!, false)
            seek(64360)
            assertFalse(falling.sameAs(bitmap))
            val landed = bitmap.copy(bitmap.config!!, false)
            seek(65000)
            assertTrue(landed.sameAs(bitmap))
            seek(67500)
            assertTrue(chorus.sameAs(bitmap))

            System.getenv("FLOW_FRAMES")?.let { directory ->
                File(directory).mkdirs()
                for (i in 0 until 930) {
                    seek(TitaniumFlow.START + i * 1000L / 30)
                    File(directory, "$i.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
            seek(TitaniumFlow.END)
            seek(67500)
            assertFalse(chorus.sameAs(bitmap))
            callback.startPreview()
            callback.onClick(512f, 288f)
            assertFalse(chorus.sameAs(bitmap))
        } finally {
            callback.onSurfaceDestroyed(container)
            MediaState.set(null)
            surface.release()
            texture.release()
        }
    }
}
