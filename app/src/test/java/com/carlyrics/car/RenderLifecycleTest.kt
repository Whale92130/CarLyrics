package com.carlyrics.car

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.testing.TestCarContext
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
class RenderLifecycleTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val main = Looper.getMainLooper()
    private val track = TrackInfo("Titanium", "David Guetta", null, 245134L, true,
        68130L, 1f, SystemClock.elapsedRealtime())

    private class Target(val texture: SurfaceTexture = SurfaceTexture(0)) : Surface(texture) {
        val bitmap = Bitmap.createBitmap(800, 360, Bitmap.Config.ARGB_8888)
        val container = SurfaceContainer(this, 800, 360, 160)
        private val canvas = Canvas(bitmap)
        val posted = CountDownLatch(1)
        var thread: Thread? = null
        var posts = 0
        var gpuAttempts = 0
        var failLock = false
        var failPost = false

        override fun lockHardwareCanvas(): Canvas {
            gpuAttempts++
            throw IllegalStateException("Unsupported test GPU")
        }

        override fun lockCanvas(dirty: Rect?): Canvas {
            if (failLock) throw IllegalArgumentException("Resizing")
            thread = Thread.currentThread()
            return canvas
        }

        override fun unlockCanvasAndPost(canvas: Canvas) {
            if (failPost) throw IllegalStateException("Disconnected")
            posts++
            posted.countDown()
        }
    }

    @Test fun carMenuReflectsThePhonePreference() {
        LyricsDisplaySettings.initialize(app)
        val menu = LyricsMenuScreen(TestCarContext.createCarContext(app))
        fun checked(): Boolean {
            val template = menu.onGetTemplate() as ListTemplate
            val rows = template.singleList!!.items.filterIsInstance<Row>()
            return rows.single { it.title.toString() == "60 FPS animations" }.toggle!!.isChecked
        }
        try {
            assertFalse(checked())
            LyricsDisplaySettings.setHighFrameRateEnabled(true)
            assertTrue(checked())
        } finally {
            LyricsDisplaySettings.setHighFrameRateEnabled(false)
        }
    }

    @Test fun defaultRatePersistsAndChangesTheLiveCadence() {
        LyricsDisplaySettings.initialize(app)
        val target = Target()
        val host = LyricsSurfaceCallback(app, Handler(main))
        val looper = shadowOf(main)
        try {
            assertEquals(30, LyricsDisplaySettings.targetFps)
            host.onSurfaceAvailable(target.container)
            repeat(10) { MediaState.set(track.copy(playbackPositionMillis = 68000L + it)) }
            looper.idle()
            assertEquals(1, target.posts)
            looper.idleFor(1000, TimeUnit.MILLISECONDS)
            assertEquals(31, target.posts)
            LyricsDisplaySettings.setHighFrameRateEnabled(true)
            LyricsDisplaySettings.initialize(app)
            assertEquals(60, LyricsDisplaySettings.targetFps)
            looper.idle()
            val begin = target.posts
            looper.idleFor(1000, TimeUnit.MILLISECONDS)
            assertEquals(60, target.posts - begin)
            MediaState.set(track.copy(isPlaying = false))
            looper.idle()
            val paused = target.posts
            looper.idleFor(1000, TimeUnit.MILLISECONDS)
            assertEquals(paused, target.posts)
        } finally {
            host.close()
            LyricsDisplaySettings.setHighFrameRateEnabled(false)
            MediaState.set(null)
            target.texture.release()
        }
    }

    @Test fun recoversFromLockAndPostFailuresAndCancelsOnClose() {
        LyricsDisplaySettings.initialize(app)
        val target = Target()
        val host = LyricsSurfaceCallback(app, Handler(main))
        val looper = shadowOf(main)
        try {
            LyricsDisplaySettings.setDiagnostics(true, true)
            MediaState.set(track)
            target.failLock = true
            host.onSurfaceAvailable(target.container)
            looper.idle()
            assertEquals(1, target.gpuAttempts)
            target.failLock = false
            target.failPost = true
            looper.idleFor(100, TimeUnit.MILLISECONDS)
            assertEquals(0, target.posts)
            target.failPost = false
            looper.idleFor(200, TimeUnit.MILLISECONDS)
            assertEquals(1, target.posts)
            assertEquals(1, target.gpuAttempts)
            host.onSurfaceDestroyed(target.container)
            looper.idleFor(1, TimeUnit.SECONDS)
            assertEquals(1, target.posts)
        } finally {
            host.close()
            LyricsDisplaySettings.setDiagnostics(false, false)
            MediaState.set(null)
            target.texture.release()
        }
    }

    @Test fun productionWorkerRendersOffMainAndReleasesOnClose() {
        LyricsDisplaySettings.initialize(app)
        val target = Target()
        val host = LyricsSurfaceCallback(app)
        try {
            MediaState.set(track.copy(isPlaying = false))
            host.onSurfaceAvailable(target.container)
            assertTrue(target.posted.await(5, TimeUnit.SECONDS))
            assertNotSame(main.thread, target.thread)
            assertEquals(LyricFlow.PAPER, target.bitmap.getPixel(0, 0))
        } finally {
            host.close()
            val closed = CountDownLatch(1)
            CarRenderThread.handler.post { closed.countDown() }
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            MediaState.set(null)
            target.texture.release()
        }
    }
}
