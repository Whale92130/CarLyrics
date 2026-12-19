package com.carlyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.carlyrics.car.AnimationCatalog
import com.carlyrics.car.AnimatedSong
import com.carlyrics.car.CarLyricOffsets
import com.carlyrics.car.LyricFlow
import com.carlyrics.car.FramePacer
import com.carlyrics.car.LyricsDisplaySettings
import java.util.concurrent.Executors
import java.util.concurrent.Future
import com.carlyrics.media.MediaState

class AnimationPreviewView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    internal var flow: LyricFlow? = null
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }
    private val area = Rect()
    var position: Long? = null
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(w * 510 / 1000, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(LyricFlow.PAPER)
        area.set(0, 0, width, height)
        position?.let { flow?.draw(canvas, area, it) }
    }
}

/** Demo time belongs to this screen. Live mode only reads the active media session. */
class AnimationPreviewActivity : AppCompatActivity() {
    private val catalog by lazy { AnimationCatalog(assets) }
    private lateinit var demo: AnimatedSong
    private lateinit var picker: Spinner
    private lateinit var panel: AnimationPreviewView
    private lateinit var seek: SeekBar
    private lateinit var play: Button
    private lateinit var follow: SwitchCompat
    private lateinit var time: TextView
    private lateinit var status: TextView
    private lateinit var timing: View
    private lateinit var offsetLabel: TextView
    private val offsets by lazy { CarLyricOffsets(this) }
    private var offsetMs = 0L
    private var offsetDirty = true
    private var offsetTrackKey: String? = null
    private val offsetListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        offsetDirty = true
        clock.post { render() }
    }
    private var demoMs = 0L
    private var running = true
    private var dragging = false
    private var lastTick = 0L
    private var lastSecond = -1L
    private var lastStatus = 0
    private val loader = Executors.newSingleThreadExecutor()
    private var loading: Future<*>? = null
    private var selected: AnimatedSong? = null
    private var loadGeneration = 0
    private val clock = Handler(Looper.getMainLooper())
    private var resumed = false
    private val pacer = FramePacer()
    private val tick = Runnable { if (resumed) render(scheduled = true) }
    private val listener = MediaState.Listener { runOnUiThread { if (resumed && follow.isChecked) render() } }
    private val settings = LyricsDisplaySettings.Listener { runOnUiThread { if (resumed) render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.animation_preview)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.preview_root)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<Button>(R.id.preview_back).setOnClickListener { finish() }
        panel = findViewById(R.id.preview_canvas)
        time = findViewById(R.id.preview_time)
        status = findViewById(R.id.preview_status)
        timing = findViewById(R.id.preview_timing)
        offsetLabel = findViewById(R.id.preview_offset)
        findViewById<Button>(R.id.preview_earlier).setOnClickListener { adjust(CarLyricOffsets.STEP_MS) }
        findViewById<Button>(R.id.preview_later).setOnClickListener { adjust(-CarLyricOffsets.STEP_MS) }
        findViewById<Button>(R.id.preview_reset).setOnClickListener { adjust(null) }
        status.setOnLongClickListener {
            val options = booleanArrayOf(LyricsDisplaySettings.showRenderStats, LyricsDisplaySettings.hardwareCanvas)
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Android Auto rendering")
                .setMultiChoiceItems(arrayOf("Show performance stats", "Try GPU on next connection"),
                    options) { _, index, checked -> options[index] = checked }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    LyricsDisplaySettings.setDiagnostics(options[0], options[1])
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
        play = findViewById(R.id.preview_play)
        follow = findViewById(R.id.preview_follow)
        seek = findViewById(R.id.preview_seek)
        picker = findViewById(R.id.preview_song)
        val songs = catalog.songs
        if (songs.isEmpty()) {
            status.setText(R.string.preview_empty)
            listOf(panel, picker, time, play, seek, follow).forEach { it.visibility = View.GONE }
            return
        }
        val current = catalog.match(MediaState.current)
        demo = songs.find { it.id == savedInstanceState?.getString("song") } ?: current ?: songs.first()
        picker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item,
            songs.map { it.title + " · " + it.artist }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        picker.setSelection(songs.indexOf(demo))
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (demo === songs[position]) return
                demo = songs[position]
                demoMs = 0L
                lastTick = SystemClock.elapsedRealtime()
                running = true
                render()
            }
        }
        demoMs = savedInstanceState?.getLong("position") ?: 0L
        running = savedInstanceState?.getBoolean("playing") ?: true
        follow.isChecked = savedInstanceState?.getBoolean("live")
            ?: (current?.positionFor(MediaState.current, SystemClock.elapsedRealtime()) != null)
        follow.setOnCheckedChangeListener { _, _ ->
            lastTick = SystemClock.elapsedRealtime()
            render()
        }
        play.setOnClickListener {
            if (demoMs == demo.duration) demoMs = 0L
            running = !running
            lastTick = SystemClock.elapsedRealtime()
            render()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                demoMs = value.toLong()
                lastTick = SystemClock.elapsedRealtime()
                render()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                lastTick = SystemClock.elapsedRealtime()
                render()
            }
        })
    }

    private fun adjust(step: Long?) {
        val song = selected ?: return
        val track = MediaState.current?.takeIf { catalog.match(it) === song }
        if (follow.isChecked && track == null) return
        if (step == null) offsets.reset(song) else offsets.adjust(track, song, step)
    }

    override fun onResume() {
        super.onResume()
        if (!::demo.isInitialized) return
        lastTick = SystemClock.elapsedRealtime()
        resumed = true
        offsetDirty = true
        offsets.observe(offsetListener)
        MediaState.observe(listener)
        LyricsDisplaySettings.observe(settings)
    }

    override fun onPause() {
        resumed = false
        offsets.stopObserving(offsetListener)
        MediaState.stopObserving(listener)
        LyricsDisplaySettings.stopObserving(settings)
        clock.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        loader.shutdownNow()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::demo.isInitialized) outState.putString("song", demo.id)
        outState.putLong("position", demoMs)
        outState.putBoolean("playing", running)
        outState.putBoolean("live", follow.isChecked)
        super.onSaveInstanceState(outState)
    }

    private fun render(scheduled: Boolean = false) {
        if (!resumed) return
        clock.removeCallbacks(tick)
        if (!scheduled) pacer.reanchor()
        val start = SystemClock.uptimeMillis()
        val now = SystemClock.elapsedRealtime()
        val live = follow.isChecked
        val track = MediaState.current
        if (!live && running && !dragging) {
            demoMs = (demoMs + now - lastTick).coerceAtMost(demo.duration)
            if (demoMs == demo.duration) running = false
        }
        lastTick = now
        val song = if (live) catalog.match(track) else demo
        if (selected !== song) {
            timing.visibility = View.GONE
            offsetDirty = true
            selected = song
            val generation = ++loadGeneration
            loading?.cancel(false)
            loading = null
            panel.flow = null
            if (song != null) {
                // Only the loader touches the renderer cache. Transfer completed flows to the UI.
                loading = loader.submit {
                    val prepared = catalog.rendererFor(song)
                    clock.post {
                        if (!isDestroyed && generation == loadGeneration) {
                            loading = null
                            panel.flow = prepared
                            lastTick = SystemClock.elapsedRealtime()
                            render()
                        }
                    }
                }
            }
        }
        if (loading != null) return
        val flow = panel.flow
        val position = when {
            flow == null -> null
            live -> song?.positionFor(track, now)?.let {
                (it + (track?.visualCorrection(now) ?: 0L)).coerceIn(0L, song.duration - 1)
            }
            else -> demoMs
        }
        timing.visibility = if (position == null) View.GONE else View.VISIBLE
        if (offsetDirty || offsetTrackKey != track?.lookupKey) {
            offsetDirty = false
            offsetTrackKey = track?.lookupKey
            offsetMs = offsets.read(track?.takeIf { catalog.match(it) === song }, song)
            val sign = if (offsetMs > 0) "+" else ""
            offsetLabel.text = getString(R.string.preview_offset, sign + "%.1f".format(offsetMs / 1000.0))
        }
        panel.position = position?.let { (it + offsetMs).coerceIn(0L, requireNotNull(song).duration - 1) }
        val duration = song?.duration ?: 0L
        if (seek.max != duration.toInt()) {
            seek.max = duration.toInt()
            lastSecond = -1L
        }
        val label = when {
            !live && flow == null -> R.string.preview_empty
            !live -> R.string.preview_demo
            position == null -> R.string.preview_waiting
            else -> R.string.preview_live
        }
        if (lastStatus != label) {
            lastStatus = label
            status.setText(label)
            panel.visibility = if (position == null) View.GONE else View.VISIBLE
            time.visibility = panel.visibility
            seek.visibility = panel.visibility
            picker.visibility = if (live) View.GONE else View.VISIBLE
            seek.isEnabled = !live
            play.visibility = if (live || position == null) View.GONE else View.VISIBLE
        }
        val second = (position ?: 0L) / 1000L
        if (lastSecond != second) {
            lastSecond = second
            time.text = getString(R.string.preview_time, second / 60, second % 60, duration / 60000, duration / 1000 % 60)
        }
        if (!dragging) seek.progress = position?.toInt() ?: 0
        val action = when {
            running -> R.string.preview_pause
            demoMs == demo.duration -> R.string.preview_replay
            else -> R.string.preview_play
        }
        if (play.tag != action) {
            play.tag = action
            play.setText(action)
        }
        val moving = if (live) position != null && track?.isPlaying == true && track.playbackSpeed > 0
            else position != null && running && !dragging
        if (moving) {
            val still = (!live || (track?.playbackSpeed ?: 0f) <= 2f) &&
                flow != null && position != null && flow.isStationary(position)
            val rate = if (still) 10 else LyricsDisplaySettings.targetFps
            clock.postAtTime(tick, pacer.next(start, SystemClock.uptimeMillis(), rate))
        } else pacer.reset()
    }
}
