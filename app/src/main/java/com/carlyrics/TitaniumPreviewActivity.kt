package com.carlyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.carlyrics.car.TitaniumFlow
import com.carlyrics.media.MediaState

class TitaniumPreviewView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val flow = TitaniumFlow(context.assets)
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
        canvas.drawColor(TitaniumFlow.PAPER)
        area.set(0, 0, width, height)
        position?.let { flow.draw(canvas, area, it) }
    }
}

/** Demo time belongs to this screen. Live mode only reads the active media session. */
class TitaniumPreviewActivity : AppCompatActivity() {
    private lateinit var panel: TitaniumPreviewView
    private lateinit var seek: SeekBar
    private lateinit var play: Button
    private lateinit var follow: SwitchCompat
    private lateinit var time: TextView
    private lateinit var status: TextView
    private var demoMs = 0L
    private var running = true
    private var dragging = false
    private var lastTick = 0L
    private var lastSecond = -1L
    private var lastStatus = 0
    private val tick = Runnable { render() }
    private val listener = MediaState.Listener { runOnUiThread { if (follow.isChecked) render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.titanium_preview)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.preview_root)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<Button>(R.id.preview_back).setOnClickListener { finish() }
        panel = findViewById(R.id.preview_canvas)
        time = findViewById(R.id.preview_time)
        status = findViewById(R.id.preview_status)
        play = findViewById(R.id.preview_play)
        follow = findViewById(R.id.preview_follow)
        seek = findViewById(R.id.preview_seek)
        seek.max = TitaniumFlow.END.toInt()
        demoMs = savedInstanceState?.getLong("position") ?: 0L
        running = savedInstanceState?.getBoolean("playing") ?: true
        follow.isChecked = savedInstanceState?.getBoolean("live")
            ?: (TitaniumFlow.positionFor(MediaState.current, SystemClock.elapsedRealtime()) != null)
        follow.setOnCheckedChangeListener { _, _ ->
            lastTick = SystemClock.elapsedRealtime()
            render()
        }
        play.setOnClickListener {
            if (demoMs == TitaniumFlow.END) demoMs = 0L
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

    override fun onResume() {
        super.onResume()
        lastTick = SystemClock.elapsedRealtime()
        MediaState.observe(listener)
        render()
    }

    override fun onPause() {
        MediaState.stopObserving(listener)
        panel.removeCallbacks(tick)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("position", demoMs)
        outState.putBoolean("playing", running)
        outState.putBoolean("live", follow.isChecked)
        super.onSaveInstanceState(outState)
    }

    private fun render() {
        panel.removeCallbacks(tick)
        val now = SystemClock.elapsedRealtime()
        val live = follow.isChecked
        val track = MediaState.current
        if (!live && running && !dragging) {
            demoMs = (demoMs + now - lastTick).coerceAtMost(TitaniumFlow.END)
            if (demoMs == TitaniumFlow.END) running = false
        }
        lastTick = now
        val position = if (live) TitaniumFlow.positionFor(track, now) else demoMs
        panel.position = position
        val label = when {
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
            seek.isEnabled = !live
            play.visibility = if (live) View.GONE else View.VISIBLE
        }
        val second = (position ?: 0L) / 1000L
        if (lastSecond != second) {
            lastSecond = second
            time.text = getString(R.string.preview_time, second / 60, second % 60)
        }
        if (!dragging) seek.progress = position?.toInt() ?: 0
        val action = when {
            running -> R.string.preview_pause
            demoMs == TitaniumFlow.END -> R.string.preview_replay
            else -> R.string.preview_play
        }
        if (play.tag != action) {
            play.tag = action
            play.setText(action)
        }
        val moving = if (live) position != null && track?.isPlaying == true && track.playbackSpeed > 0
            else running && !dragging
        if (moving) panel.postDelayed(tick, 33L)
    }
}
