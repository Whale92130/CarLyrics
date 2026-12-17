package com.carlyrics

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import com.carlyrics.car.AnimationCatalog
import com.carlyrics.car.LyricsDisplaySettings
import androidx.core.view.descendants
import android.view.ViewGroup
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
class AnimationPreviewTest {
    private fun awaitSong(panel: AnimationPreviewView, id: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (panel.flow?.score?.song?.id != id && System.nanoTime() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(id, panel.flow?.score?.song?.id)
    }

    @Test fun phoneToggleUpdatesTheSavedCarSetting() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        LyricsDisplaySettings.initialize(controller.get().application)
        val screen = controller.setup().get()
        try {
            val root = screen.findViewById<ViewGroup>(android.R.id.content)
            val toggle = root.descendants.filterIsInstance<SwitchCompat>()
                .single { it.text == screen.getString(R.string.high_frame_rate) }
            assertFalse(toggle.isChecked)
            toggle.performClick()
            LyricsDisplaySettings.initialize(screen)
            assertEquals(60, LyricsDisplaySettings.targetFps)
            LyricsDisplaySettings.setHighFrameRateEnabled(false)
            assertFalse(toggle.isChecked)
        } finally {
            LyricsDisplaySettings.setHighFrameRateEnabled(false)
            controller.pause().stop().destroy()
        }
    }

    @Test fun pickerAndLivePlaybackUseEachSongsOwnData() {
        MediaState.set(null)
        val controller = Robolectric.buildActivity(AnimationPreviewActivity::class.java).setup()
        try {
            val screen = controller.get()
            val catalog = AnimationCatalog(screen.assets)
            val main = shadowOf(Looper.getMainLooper())
            val picker = screen.findViewById<Spinner>(R.id.preview_song)
            val seek = screen.findViewById<SeekBar>(R.id.preview_seek)
            val panel = screen.findViewById<AnimationPreviewView>(R.id.preview_canvas)
            assertEquals(catalog.songs.size, picker.count)
            for ((i, song) in catalog.songs.withIndex()) {
                picker.setSelection(i)
                main.idleFor(100, TimeUnit.MILLISECONDS)
                awaitSong(panel, song.id)
                assertEquals(song.duration.toInt(), seek.max)
            }
            screen.findViewById<SwitchCompat>(R.id.preview_follow).performClick()
            for (song in catalog.songs.reversed()) {
                MediaState.set(TrackInfo(song.title, song.artist, null, song.duration,
                    playbackPositionMillis = 0L, playbackSpeed = 0f, playbackUpdatedAtElapsedMillis = 0L))
                main.idle()
                awaitSong(panel, song.id)
                assertEquals(song.duration.toInt(), seek.max)
                assertEquals(0L, panel.position)
            }
        } finally {
            controller.pause().stop().destroy()
            MediaState.set(null)
        }
    }

    @Test fun demoAndLiveClocksAreIndependent() {
        MediaState.set(null)
        val controller = Robolectric.buildActivity(AnimationPreviewActivity::class.java).setup()
        try {
            val screen = controller.get()
            val looper = shadowOf(Looper.getMainLooper())
            val panel = screen.findViewById<AnimationPreviewView>(R.id.preview_canvas)
            val play = screen.findViewById<Button>(R.id.preview_play)
            val seek = screen.findViewById<SeekBar>(R.id.preview_seek)
            val follow = screen.findViewById<SwitchCompat>(R.id.preview_follow)
            val firstId = AnimationCatalog(screen.assets).songs.first().id
            awaitSong(panel, firstId)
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
            awaitSong(panel, "titanium")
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
            awaitSong(panel, firstId)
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
