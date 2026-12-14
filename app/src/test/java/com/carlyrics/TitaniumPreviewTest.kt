package com.carlyrics

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import androidx.appcompat.widget.SwitchCompat
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w390dp-h844dp-night")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitaniumPreviewTest {
    @Test fun demoAndLiveClocksAreIndependent() {
        MediaState.set(null)
        val controller = Robolectric.buildActivity(TitaniumPreviewActivity::class.java).setup()
        try {
            val screen = controller.get()
            val looper = shadowOf(Looper.getMainLooper())
            val panel = screen.findViewById<TitaniumPreviewView>(R.id.preview_canvas)
            val play = screen.findViewById<Button>(R.id.preview_play)
            val seek = screen.findViewById<SeekBar>(R.id.preview_seek)
            val follow = screen.findViewById<SwitchCompat>(R.id.preview_follow)
            looper.idleFor(300, TimeUnit.MILLISECONDS)
            assertTrue(seek.progress > 0)
            play.performClick()
            val beforeSeek = seek.progress
            seek.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            looper.idleFor(300, TimeUnit.MILLISECONDS)
            assertTrue(seek.progress > beforeSeek)
            val paused = panel.position
            looper.idleFor(250, TimeUnit.MILLISECONDS)
            assertEquals(paused, panel.position)
            follow.performClick()
            assertEquals(View.GONE, panel.visibility)
            val track = TrackInfo("Titanium", "David Guetta", null, 245134L,
                playbackPositionMillis = 68130L, playbackSpeed = 1f, playbackUpdatedAtElapsedMillis = 0L)
            MediaState.set(track)
            looper.idle()
            assertEquals(View.VISIBLE, panel.visibility)
            assertFalse(seek.isEnabled)
            assertEquals(68130L, panel.position)
            System.getenv("FLOW_FRAMES")?.let { directory ->
                val root = screen.window.decorView
                val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(image))
                java.io.File(directory, "phone.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                image.recycle()
            }
            MediaState.set(track.copy(title = "Other"))
            assertEquals(View.GONE, panel.visibility)
            follow.performClick()
            assertTrue(seek.isEnabled)
            assertEquals(paused, panel.position)
            play.performClick()
            looper.idleFor(300, TimeUnit.MILLISECONDS)
            assertTrue(panel.position!! > paused!!)
            assertEquals("Other", MediaState.current?.title)
            controller.pause()
            val stopped = panel.position
            looper.idleFor(500, TimeUnit.MILLISECONDS)
            assertEquals(stopped, panel.position)
        } finally {
            controller.stop().destroy()
            MediaState.set(null)
        }
    }
}
