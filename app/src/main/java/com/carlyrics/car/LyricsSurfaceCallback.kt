package com.carlyrics.car

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import android.os.SystemClock
import android.util.Log
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.carlyrics.lyrics.CurrentLyric
import com.carlyrics.lyrics.LyricsState
import com.carlyrics.media.MediaControls
import com.carlyrics.media.MediaState
import com.carlyrics.media.SpecialTracks
import com.carlyrics.media.TrackInfo
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

// The worker lives for the process, holds no Context and sleeps when no surface is active.
internal object CarRenderThread {
    val handler by lazy { Handler(HandlerThread("LyricsRenderer").apply { start() }.looper) }
}

/**
 * Draws the current LRCLIB lyric line onto the
 * [NavigationTemplate][androidx.car.app.navigation.model.NavigationTemplate] map surface.
 *
 * The text is dynamically sized so the current lyric stays within two lines
 * without being clipped by the surface edges.
 */
class LyricsSurfaceCallback(
    context: Context,
    private val worker: Handler = CarRenderThread.handler
) : SurfaceCallback {

    private var surfaceContainer: SurfaceContainer? = null
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null
    private var animatedTrackKey: String? = null
    private var displayedLyricText: String? = null
    private var previousLyricText: String? = null
    private var lyricTransitionStartedAtElapsedMillis: Long = 0L
    private var lyricTapBounds: RectF? = null
    private var getMarriedButtonBounds: RectF? = null
    private var dismissedGetMarriedTrackKey: String? = null
    private var isMarriedNextYear = false
    private val contentArea = Rect()
    private val stableContent = Rect()
    private val lyricsArea = Rect()
    private val backdrop = Rect()
    private val timingFooter = Rect()
    private val iconPath = Path()
    private val controlsArea = Rect()
    private var controlsShown = false
    private var timingShown = false
    private var timingLabelBounds = RectF()
    private val transportButtons = mutableListOf<TransportButton>()

    private val catalog by lazy { AnimationCatalog(context.assets) }
    private val offsets = CarLyricOffsets(context)
    private var offsetDirty = true
    private val offsetListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        dispatch {
            offsetDirty = true
            requestRender()
        }
    }
    private var displayedTrack: TrackInfo? = null
    private var offsetMs = 0L
        set(value) {
            field = value
            val sign = if (value < 0) "−" else if (value > 0) "+" else ""
            val tenths = kotlin.math.abs(value) / CarLyricOffsets.STEP_MS
            offsetLabel = "$sign${tenths / 10}.${tenths % 10}s"
        }
    private var offsetLabel = "0.0s"
    private val timingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private var drawingAnimation = false

    private val pacer = FramePacer()
    private var stats: RenderStats? = null
    private var hardware = false
    private var failedFrames = 0
    private var stationary = false
    private val pending = AtomicBoolean()
    private val redraw = Runnable {
        pending.set(false)
        render()
    }

    private fun requestRender() {
        if (pending.compareAndSet(false, true)) worker.post(redraw)
    }

    private fun dispatch(action: () -> Unit) {
        if (Looper.myLooper() === worker.looper) action() else worker.post { action() }
    }

    private val timingZone = RectF()
    private var timingVisible = false
    private val hideTiming = Runnable {
        timingVisible = false
        render()
    }

    private fun showTiming() {
        timingVisible = true
        worker.removeCallbacks(hideTiming)
        worker.postDelayed(hideTiming, 5000L)
    }

    private val ticker = Runnable {
        if (!pending.get()) render(scheduled = true)
    }
    private val trackListener = MediaState.Listener { requestRender() }
    private val settingsListener = LyricsDisplaySettings.Listener { requestRender() }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        LyricsDisplaySettings.setMeasuredSurfaceSize(surfaceContainer.width, surfaceContainer.height)
        dispatch {
            val previous = this.surfaceContainer
            if (previous == null) {
                hardware = LyricsDisplaySettings.hardwareCanvas
                offsetDirty = true
                offsets.observe(offsetListener)
                MediaState.observe(trackListener)
                LyricsDisplaySettings.observe(settingsListener)
            } else if (previous.surface !== surfaceContainer.surface) {
                previous.surface?.release()
            }
            this.surfaceContainer = surfaceContainer
            failedFrames = 0
            requestRender()
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        val bounds = Rect(visibleArea)
        dispatch {
            this.visibleArea = bounds
            requestRender()
        }
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        val bounds = Rect(stableArea)
        dispatch {
            this.stableArea = bounds
            requestRender()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = close()

    internal fun close() = dispatch {
        offsets.stopObserving(offsetListener)
        MediaState.stopObserving(trackListener)
        LyricsDisplaySettings.stopObserving(settingsListener)
        worker.removeCallbacks(ticker)
        worker.removeCallbacks(redraw)
        pending.set(false)
        drawingAnimation = false
        worker.removeCallbacks(hideTiming)
        timingVisible = false
        timingZone.setEmpty()
        displayedTrack = null
        pacer.reset()
        surfaceContainer?.surface?.release()
        surfaceContainer = null
        visibleArea = null
        stableArea = null
        lyricTapBounds = null
        getMarriedButtonBounds = null
        transportButtons.clear()
        stats = null
        resetLyricTransition()
    }

    override fun onClick(x: Float, y: Float) = dispatch { handleClick(x, y) }

    private fun handleClick(x: Float, y: Float) {
        if (surfaceContainer == null) return
        if (!timingVisible && timingZone.contains(x, y)) {
            showTiming()
            render()
            return
        }
        if (timingVisible && !timingZone.contains(x, y)) {
            timingVisible = false
            worker.removeCallbacks(hideTiming)
            if (transportButtons.none { it.bounds.contains(x, y) }) {
                render()
                return
            }
        }
        if (getMarriedButtonBounds?.contains(x, y) == true) {
            val current = MediaState.current ?: return
            if (current.lookupKey != displayedTrack?.lookupKey) return
            dismissedGetMarriedTrackKey = current.lookupKey
            getMarriedButtonBounds = null
            MediaControls.seekToAndPlay(SpecialTracks.MARRIED_NEXT_YEAR_SEEK_MILLIS)
            render()
            return
        }

        val action = transportButtons.firstOrNull { button ->
            button.bounds.contains(x, y)
        }?.action

        if (action != null) {
            when (action) {
                TransportAction.Previous -> MediaControls.skipToPrevious()
                TransportAction.PlayPause -> MediaControls.togglePlayPause()
                TransportAction.Next -> MediaControls.skipToNext()
                TransportAction.Earlier, TransportAction.Later -> {
                    val track = MediaState.current ?: return
                    if (track.lookupKey != displayedTrack?.lookupKey) return
                    showTiming()
                    val step = CarLyricOffsets.STEP_MS
                    offsetMs = offsets.adjust(track, catalog.match(track), if (action == TransportAction.Earlier) step else -step)
                    resetLyricTransition()
                }
            }
            render()
            return
        }

        if (lyricTapBounds?.contains(x, y) == true) {
            LyricsDisplaySettings.reset()
            render()
        }
    }

    private fun acquire(surface: Surface): Canvas? {
        if (hardware) {
            try {
                return surface.lockHardwareCanvas()
            } catch (error: RuntimeException) {
                hardware = false
                Log.w(TAG, "Hardware canvas unavailable, trying software", error)
            }
        }
        return try {
            surface.lockCanvas(null)
        } catch (error: RuntimeException) {
            retrySurface(error)
            null
        }
    }

    private fun retrySurface(error: RuntimeException) {
        // Some hosts invalidate buffers before delivering onSurfaceDestroyed.
        if (failedFrames++ == 0) Log.w(TAG, "Surface unavailable", error)
        pacer.reset()
        if (failedFrames <= 4) worker.postDelayed(ticker, 100L shl (failedFrames - 1))
    }

    private var frameTime = 0L

    private fun render(scheduled: Boolean = false) {
        if (!scheduled) {
            worker.removeCallbacks(ticker)
            pacer.reanchor()
        }
        val container = surfaceContainer ?: return
        val surface = container.surface ?: return
        val start = SystemClock.uptimeMillis()
        val track = MediaState.current
        if (track?.lookupKey != displayedTrack?.lookupKey) {
            timingVisible = false
            worker.removeCallbacks(hideTiming)
            offsetDirty = true
        }
        if (offsetDirty) {
            offsetDirty = false
            offsetMs = offsets.read(track, catalog.match(track))
        }
        if (displayedTrack !== track) {
            isMarriedNextYear = SpecialTracks.isMarriedNextYear(track)
            if (dismissedGetMarriedTrackKey != track?.lookupKey) dismissedGetMarriedTrackKey = null
        }
        displayedTrack = track
        // The prompt owns the screen until tapped, even for a bundled animation.
        val showProposal = track != null && isMarriedNextYear && dismissedGetMarriedTrackKey == null
        val flow = if (!showProposal && LyricsDisplaySettings.animatedLyricsEnabled) {
            catalog.rendererFor(catalog.match(track))
        } else null
        stats = if (LyricsDisplaySettings.showRenderStats) stats ?: RenderStats() else null
        val canvas = acquire(surface) ?: return
        val saved = canvas.save()
        try {
            val area = drawableArea(canvas, container)
            timingZone.setEmpty()
            if (track != null) {
                val size = timingSize(area)
                timingZone.set(area.right - 3.5f * size - 16f, area.bottom - size - 24f,
                    area.right.toFloat(), area.bottom.toFloat())
            }
            // Shift lyrics after matching the recording. Keep real media time for progress.
            val song = flow?.score?.song
            frameTime = SystemClock.elapsedRealtime()
            val position = song?.positionFor(track, frameTime)?.let {
                (it + offsetMs + (track?.visualCorrection(frameTime) ?: 0L)).coerceIn(0L, song.duration - 1L)
            }
            drawingAnimation = position != null
            stationary = position != null && track != null && track.playbackSpeed <= 2f && flow.isStationary(position)
            canvas.drawColor(if (drawingAnimation) LyricFlow.PAPER else backgroundColor())
            if (flow != null && position != null && track != null) {
                resetLyricTransition()
                lyricTapBounds = null
                getMarriedButtonBounds = null
                lyricsArea.set(area)
                if (shouldShowTransportControls()) {
                    lyricsArea.right -= transportControlsReservedWidth(area).roundToInt()
                }
                val reserve = flow.breaks.footerReserve(position)
                lyricsArea.bottom -= (FOOTER_BOTTOM_MARGIN + footerTextSize(area) * 1.3f * reserve).roundToInt()
                val showFooter = flow.score.showFooter(position)
                // The host may hide the top action strip. Let the backdrop extend behind it,
                // while lyrics, buttons and their hit targets stay in the stable content area.
                backdrop.set(area.left, minOf(0, area.top), area.right, area.bottom)
                flow.draw(canvas, backdrop, position, lyricsArea) { onBrightDrop ->
                    val player = canvas.save()
                    canvas.clipRect(area)
                    configurePaints(onBrightDrop)
                    drawPlayer(canvas, area, track, showFooter)
                    canvas.restoreToCount(player)
                }
            } else {
                canvas.clipRect(area)
                configurePaints()
                if (showProposal) {
                    drawGetMarriedButton(canvas, area, track)
                } else {
                    getMarriedButtonBounds = null
                    drawCenteredLyrics(canvas, area, track)
                }
                if (track != null) drawPlayer(canvas, area, track, true) else transportButtons.clear()
            }
            stats?.draw(canvas, area, if (position == null) "Standard" else flow.stage(position),
                position ?: track?.estimatedPositionMillis(frameTime), offsetLabel)
        } finally {
            canvas.restoreToCount(saved)
            try {
                surface.unlockCanvasAndPost(canvas)
                failedFrames = 0
            } catch (error: RuntimeException) {
                retrySurface(error)
            }
        }
        if (failedFrames == 0) {
            val end = SystemClock.uptimeMillis()
            updateTicker(start, end)
            stats?.posted(start, end, pacer)
        }
    }

    private fun drawableArea(canvas: Canvas, container: SurfaceContainer): Rect {
        val visible = visibleArea
        when {
            visible != null && !visible.isEmpty -> contentArea.set(visible)
            canvas.width > 0 && canvas.height > 0 -> contentArea.set(0, 0, canvas.width, canvas.height)
            !canvas.getClipBounds(contentArea) -> contentArea.set(0, 0,
                container.width.coerceAtLeast(1), container.height.coerceAtLeast(1))
        }
        // A resize can briefly leave non-overlapping host bounds. Keep the visible area then.
        val stable = stableArea
        return if (stable != null && !stable.isEmpty && stableContent.setIntersect(contentArea, stable)) {
            stableContent
        } else contentArea
    }

    private fun drawPlayer(canvas: Canvas, area: Rect, track: TrackInfo, showFooter: Boolean) {
        val controls = shouldShowTransportControls()
        if (controls || timingVisible) drawTransportControls(canvas, area, controls)
        else transportButtons.clear()
        if (showFooter) {
            val footer = if (timingVisible) timingFooter.apply {
                set(area)
                right = timingZone.left.toInt()
            } else area
            drawSongFooter(canvas, footer, track)
        }
        drawProgressBar(canvas, area, track)
    }

    private val footerArea = Rect()
    private var footerTitle: String? = null
    private var footerArtist: String? = null
    private var footerSaved = false
    private var footerAnimated = false
    private var footerLabel = ""
    private var footerWidth = 0f
    private var footerLeft = 0f
    private var footerBaseline = 0f

    private fun drawSongFooter(canvas: Canvas, area: Rect, track: TrackInfo) {
        if (area != footerArea || track.title != footerTitle || track.artist != footerArtist ||
            track.lyricsSavedOnDevice != footerSaved || drawingAnimation != footerAnimated) {
            footerArea.set(area)
            footerTitle = track.title
            footerArtist = track.artist
            footerSaved = track.lyricsSavedOnDevice
            footerAnimated = drawingAnimation
            META_PAINT.textSize = footerTextSize(area)
            val label = listOfNotNull(track.title, track.artist).joinToString(" - ")
            val iconWidth = if (footerSaved) DOWNLOAD_ICON_GAP + DOWNLOAD_ICON_SIZE else 0f
            val maxWidth = (area.width() - FOOTER_HORIZONTAL_MARGIN * 2f - iconWidth).coerceAtLeast(1f)
            footerLabel = ellipsize(label, META_PAINT, maxWidth)
            footerWidth = META_PAINT.measureText(footerLabel)
            footerLeft = area.exactCenterX() - (footerWidth + iconWidth) / 2f
            footerBaseline = area.bottom - FOOTER_BOTTOM_MARGIN - META_PAINT.descent()
        }

        val originalAlign = META_PAINT.textAlign
        META_PAINT.textAlign = Paint.Align.LEFT
        canvas.drawText(footerLabel, footerLeft, footerBaseline, META_PAINT)
        META_PAINT.textAlign = originalAlign

        if (track.lyricsSavedOnDevice) {
            drawDownloadIcon(canvas, footerLeft + footerWidth + DOWNLOAD_ICON_GAP, footerBaseline)
        }
    }

    private fun footerTextSize(area: Rect): Float =
        (area.height().coerceAtLeast(1) *
            FOOTER_TEXT_SIZE_HEIGHT_RATIO *
            footerTextAspectScale(area) *
            FOOTER_TEXT_SIZE_MULTIPLIER * (if (drawingAnimation) 1.10f else 1f))
            .coerceAtLeast(MIN_FOOTER_TEXT_SIZE)

    private fun footerTextAspectScale(area: Rect): Float {
        val height = area.height()
        if (height <= 0) return 1f
        val aspect = area.width().toFloat() / height.toFloat()
        return sqrt(aspect / FOOTER_TEXT_REFERENCE_ASPECT_RATIO)
            .coerceIn(MIN_FOOTER_TEXT_ASPECT_SCALE, MAX_FOOTER_TEXT_ASPECT_SCALE)
    }

    private fun drawProgressBar(canvas: Canvas, area: Rect, track: TrackInfo) {
        val duration = track.durationMillis ?: return
        if (duration <= 0L) return

        val position = track.estimatedPositionMillis(frameTime) ?: return
        val progress = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        val margin = if (drawingAnimation) area.width() * .025f else PROGRESS_HORIZONTAL_MARGIN
        val left = area.left + margin
        val right = area.right - margin
        if (right <= left) return

        val y = area.bottom - PROGRESS_BOTTOM_MARGIN
        canvas.drawLine(left, y, right, y, PROGRESS_TRACK_PAINT)
        canvas.drawLine(left, y, left + (right - left) * progress, y, PROGRESS_FILL_PAINT)
    }

    private fun layoutControls(area: Rect, controls: Boolean) {
        controlsArea.set(area)
        controlsShown = controls
        timingShown = timingVisible
        transportButtons.clear()
        if (controls) transportButtons.addAll(transportButtonLayout(area))
        if (timingVisible) {
            val size = timingSize(area)
            val right = area.right - CONTROL_MARGIN
            val bottom = area.bottom - 16f
            fun slot(index: Int): RectF {
                val edge = right - index * size * 1.25f
                return RectF(edge - size, bottom - size, edge, bottom)
            }
            transportButtons.add(TransportButton(TransportAction.Later, slot(2)))
            transportButtons.add(TransportButton(TransportAction.Earlier, slot(0)))
            timingLabelBounds = slot(1)
        }
    }

    private fun drawTransportControls(canvas: Canvas, area: Rect, controls: Boolean) {
        if (transportButtons.isEmpty() || area != controlsArea ||
            controls != controlsShown || timingShown != timingVisible) layoutControls(area, controls)
        if (timingVisible) drawTimingText(canvas, timingLabelBounds, offsetLabel)
        for (index in transportButtons.indices) {
            val button = transportButtons[index]
            val radius = button.bounds.width() * TRANSPORT_BUTTON_RADIUS_RATIO
            canvas.drawRoundRect(button.bounds, radius, radius, TRANSPORT_BUTTON_PAINT)
            canvas.drawRoundRect(button.bounds, radius, radius, TRANSPORT_BUTTON_STROKE_PAINT)
            when (button.action) {
                TransportAction.Previous -> drawPreviousIcon(canvas, button.bounds)
                TransportAction.PlayPause -> drawPlayPauseIcon(canvas, button.bounds)
                TransportAction.Next -> drawNextIcon(canvas, button.bounds)
                TransportAction.Earlier -> drawTimingText(canvas, button.bounds, "+0.1")
                TransportAction.Later -> drawTimingText(canvas, button.bounds, "−0.1")
            }
        }
    }

    private fun timingSize(area: Rect): Float =
        (area.height() * .13f).coerceIn(48f, 76f).coerceAtMost(area.width() * .15f)

    private fun drawTimingText(canvas: Canvas, bounds: RectF, label: String) {
        timingPaint.color = TRANSPORT_ICON_FILL_PAINT.color
        timingPaint.textSize = bounds.width() * .34f
        val width = timingPaint.measureText(label)
        if (width > bounds.width() * .94f) timingPaint.textSize *= bounds.width() * .94f / width
        val baseline = bounds.centerY() - (timingPaint.ascent() + timingPaint.descent()) / 2
        canvas.drawText(label, bounds.centerX(), baseline, timingPaint)
    }

    private fun transportButtonLayout(area: Rect): List<TransportButton> {
        val size = transportButtonSize(area)
        val pitch = size * (1f + TRANSPORT_BUTTON_GAP_RATIO)
        val right = area.right - CONTROL_MARGIN - size
        fun button(action: TransportAction, x: Float, row: Int): TransportButton {
            val y = area.exactCenterY() + row * pitch - size / 2
            return TransportButton(action, RectF(x, y, x + size, y + size))
        }
        return listOf(
            button(TransportAction.Previous, right, -1),
            button(TransportAction.PlayPause, right, 0),
            button(TransportAction.Next, right, 1)
        )
    }

    private fun transportButtonSize(area: Rect): Float =
        (area.height() * .155f).coerceAtLeast(48f)
            .coerceAtMost(minOf(area.height() * .21f, area.width() * .12f))

    private fun transportControlsReservedWidth(area: Rect): Float =
        CONTROL_MARGIN + transportButtonSize(area) + if (drawingAnimation) 8f else TRANSPORT_TEXT_CLEARANCE

    private fun drawPreviousIcon(canvas: Canvas, bounds: RectF) {
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val w = bounds.width()
        val barX = cx - w * 0.20f
        val triangleLeft = cx + w * 0.18f
        val triangleRight = cx - w * 0.08f
        val top = cy - w * 0.18f
        val bottom = cy + w * 0.18f

        canvas.drawLine(barX, top, barX, bottom, TRANSPORT_ICON_STROKE_PAINT)
        val path = iconPath.apply {
            rewind()
            moveTo(triangleLeft, top)
            lineTo(triangleRight, cy)
            lineTo(triangleLeft, bottom)
            close()
        }
        canvas.drawPath(path, TRANSPORT_ICON_FILL_PAINT)
    }

    private fun drawNextIcon(canvas: Canvas, bounds: RectF) {
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val w = bounds.width()
        val barX = cx + w * 0.20f
        val triangleLeft = cx - w * 0.18f
        val triangleRight = cx + w * 0.08f
        val top = cy - w * 0.18f
        val bottom = cy + w * 0.18f

        val path = iconPath.apply {
            rewind()
            moveTo(triangleLeft, top)
            lineTo(triangleRight, cy)
            lineTo(triangleLeft, bottom)
            close()
        }
        canvas.drawPath(path, TRANSPORT_ICON_FILL_PAINT)
        canvas.drawLine(barX, top, barX, bottom, TRANSPORT_ICON_STROKE_PAINT)
    }

    private fun drawPlayPauseIcon(canvas: Canvas, bounds: RectF) {
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val w = bounds.width()
        if (displayedTrack?.showPause == true) {
            val barWidth = w * 0.08f
            val barHeight = w * 0.34f
            val gap = w * 0.09f
            canvas.drawRoundRect(
                cx - gap - barWidth, cy - barHeight / 2f, cx - gap, cy + barHeight / 2f,
                barWidth / 2f,
                barWidth / 2f,
                TRANSPORT_ICON_FILL_PAINT
            )
            canvas.drawRoundRect(
                cx + gap, cy - barHeight / 2f, cx + gap + barWidth, cy + barHeight / 2f,
                barWidth / 2f,
                barWidth / 2f,
                TRANSPORT_ICON_FILL_PAINT
            )
        } else {
            val path = iconPath.apply {
                rewind()
                moveTo(cx - w * 0.12f, cy - w * 0.20f)
                lineTo(cx - w * 0.12f, cy + w * 0.20f)
                lineTo(cx + w * 0.20f, cy)
                close()
            }
            canvas.drawPath(path, TRANSPORT_ICON_FILL_PAINT)
        }
    }

    private fun drawDownloadIcon(canvas: Canvas, left: Float, textBaseline: Float) {
        val textTop = textBaseline + META_PAINT.ascent()
        val textBottom = textBaseline + META_PAINT.descent()
        val top = textTop + (textBottom - textTop - DOWNLOAD_ICON_SIZE) / 2f
        val centerX = left + DOWNLOAD_ICON_SIZE / 2f
        val arrowTop = top + DOWNLOAD_ICON_SIZE * 0.12f
        val arrowBottom = top + DOWNLOAD_ICON_SIZE * 0.58f
        val headInset = DOWNLOAD_ICON_SIZE * 0.22f
        val trayTop = top + DOWNLOAD_ICON_SIZE * 0.78f
        val trayLeft = left + DOWNLOAD_ICON_SIZE * 0.22f
        val trayRight = left + DOWNLOAD_ICON_SIZE * 0.78f

        canvas.drawLine(centerX, arrowTop, centerX, arrowBottom, ICON_PAINT)
        canvas.drawLine(centerX, arrowBottom, centerX - headInset, arrowBottom - headInset, ICON_PAINT)
        canvas.drawLine(centerX, arrowBottom, centerX + headInset, arrowBottom - headInset, ICON_PAINT)
        canvas.drawLine(trayLeft, trayTop, trayRight, trayTop, ICON_PAINT)
        canvas.drawLine(trayLeft, trayTop, trayLeft, trayTop - DOWNLOAD_ICON_SIZE * 0.15f, ICON_PAINT)
        canvas.drawLine(trayRight, trayTop, trayRight, trayTop - DOWNLOAD_ICON_SIZE * 0.15f, ICON_PAINT)
    }

    private fun drawCenteredLyrics(canvas: Canvas, area: Rect, track: TrackInfo?) {
        lyricTapBounds = null
        getMarriedButtonBounds = null
        val now = frameTime
        val targetText = CurrentLyric.textFor(track, now, offsetMs + (track?.visualCorrection(now) ?: 0L))
        updateLyricTransition(track?.lookupKey, targetText, now)

        val previousText = previousLyricText
        val transitionProgress = lyricTransitionProgress(now)
        if (previousText != null && transitionProgress < 1f) {
            val eased = easeOutCubic(transitionProgress)
            val previousAlpha = (1f - transitionProgress * PREVIOUS_LYRIC_FADE_MULTIPLIER)
                .coerceIn(0f, 1f)
            val offset = (area.height() * LYRIC_TRANSITION_OFFSET_RATIO)
                .coerceIn(MIN_LYRIC_TRANSITION_OFFSET, MAX_LYRIC_TRANSITION_OFFSET)
            drawCenteredText(
                canvas = canvas,
                area = area,
                track = track,
                text = previousText,
                alpha = previousAlpha,
                verticalOffset = -offset * eased,
                darken = eased * PREVIOUS_LYRIC_DARKEN_WEIGHT,
                recordTapBounds = false
            )
            drawCenteredText(
                canvas = canvas,
                area = area,
                track = track,
                text = targetText,
                alpha = eased,
                verticalOffset = offset * (1f - eased),
                darken = 0f,
                recordTapBounds = true
            )
        } else {
            previousLyricText = null
            drawCenteredText(
                canvas = canvas,
                area = area,
                track = track,
                text = targetText,
                alpha = 1f,
                verticalOffset = 0f,
                darken = 0f,
                recordTapBounds = true
            )
        }
    }

    private fun drawGetMarriedButton(canvas: Canvas, area: Rect, track: TrackInfo?) {
        lyricTapBounds = null
        resetLyricTransition()
        val textArea = lyricContentArea(area, track)
        if (textArea.width() <= 0 || textArea.height() <= 0) return

        val maxButtonWidth = textArea.width().toFloat()
        val buttonWidth = (maxButtonWidth * MARRIED_BUTTON_WIDTH_RATIO * MARRIED_BUTTON_SIZE_MULTIPLIER)
            .coerceAtLeast(MIN_MARRIED_BUTTON_WIDTH * MARRIED_BUTTON_SIZE_MULTIPLIER)
            .coerceAtMost(maxButtonWidth)
        val buttonHeight = (textArea.height() * MARRIED_BUTTON_HEIGHT_RATIO * MARRIED_BUTTON_SIZE_MULTIPLIER)
            .coerceIn(
                MIN_MARRIED_BUTTON_HEIGHT * MARRIED_BUTTON_SIZE_MULTIPLIER,
                MAX_MARRIED_BUTTON_HEIGHT * MARRIED_BUTTON_SIZE_MULTIPLIER
            )
            .coerceAtMost(textArea.height().toFloat())
        val left = textArea.exactCenterX() - buttonWidth / 2f
        val top = textArea.exactCenterY() - buttonHeight / 2f
        val bounds = RectF(left, top, left + buttonWidth, top + buttonHeight)
        getMarriedButtonBounds = bounds

        val outerGlowSize = MARRIED_BUTTON_OUTER_GLOW
        val innerGlowSize = MARRIED_BUTTON_INNER_GLOW
        val outerGlow = RectF(bounds).apply { inset(-outerGlowSize, -outerGlowSize) }
        val innerGlow = RectF(bounds).apply { inset(-innerGlowSize, -innerGlowSize) }
        MARRIED_BUTTON_OUTER_GLOW_PAINT.color = MARRIED_BUTTON_OUTER_GLOW_COLOR
        MARRIED_BUTTON_INNER_GLOW_PAINT.color = MARRIED_BUTTON_INNER_GLOW_COLOR
        MARRIED_BUTTON_STROKE_PAINT.strokeWidth = MARRIED_BUTTON_STROKE_WIDTH
        canvas.drawRoundRect(
            outerGlow,
            MARRIED_BUTTON_RADIUS + outerGlowSize,
            MARRIED_BUTTON_RADIUS + outerGlowSize,
            MARRIED_BUTTON_OUTER_GLOW_PAINT
        )
        canvas.drawRoundRect(
            innerGlow,
            MARRIED_BUTTON_RADIUS + innerGlowSize,
            MARRIED_BUTTON_RADIUS + innerGlowSize,
            MARRIED_BUTTON_INNER_GLOW_PAINT
        )
        canvas.drawRoundRect(bounds, MARRIED_BUTTON_RADIUS, MARRIED_BUTTON_RADIUS, MARRIED_BUTTON_PAINT)
        canvas.drawRoundRect(bounds, MARRIED_BUTTON_RADIUS, MARRIED_BUTTON_RADIUS, MARRIED_BUTTON_STROKE_PAINT)
        fitMarriedButtonText(bounds)
        MARRIED_BUTTON_TEXT_PAINT.setShadowLayer(
            MARRIED_BUTTON_TEXT_SHADOW_RADIUS,
            0f,
            2f,
            MARRIED_BUTTON_STROKE_COLOR
        )
        val baseline = bounds.centerY() -
            (MARRIED_BUTTON_TEXT_PAINT.descent() + MARRIED_BUTTON_TEXT_PAINT.ascent()) / 2f
        canvas.drawText(MARRIED_BUTTON_TEXT, bounds.centerX(), baseline, MARRIED_BUTTON_TEXT_PAINT)
    }

    private fun drawCenteredText(
        canvas: Canvas,
        area: Rect,
        track: TrackInfo?,
        text: String,
        alpha: Float,
        verticalOffset: Float,
        darken: Float,
        recordTapBounds: Boolean
    ) {
        val textArea = lyricContentArea(area, track)
        if (textArea.width() <= 0 || textArea.height() <= 0) return

        val layout = fitText(text, TITLE_PAINT, textArea.width().toFloat(), textArea.height().toFloat())
        val originalColor = TITLE_PAINT.color
        if (darken > 0f) {
            TITLE_PAINT.shader = null
            TITLE_PAINT.color = blend(
                baseTextColor(),
                Color.BLACK,
                darken.coerceIn(0f, 1f)
            )
        } else {
            TITLE_PAINT.shader = textGradient(track?.albumColors, textArea)
        }
        TITLE_PAINT.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        val lineHeight = lineHeight(TITLE_PAINT)
        val totalHeight = lineHeight * layout.size
        val firstBaseline = textArea.exactCenterY() + verticalOffset -
            totalHeight / 2f -
            TITLE_PAINT.ascent()

        if (recordTapBounds) {
            lyricTapBounds = lyricBounds(layout, TITLE_PAINT, textArea, firstBaseline, lineHeight)
        }

        var baseline = firstBaseline

        for (line in layout) {
            canvas.drawText(line, textArea.exactCenterX(), baseline, TITLE_PAINT)
            baseline += lineHeight
        }
        TITLE_PAINT.alpha = 255
        TITLE_PAINT.color = originalColor
        TITLE_PAINT.shader = null
    }

    private fun lyricContentArea(area: Rect, track: TrackInfo?): Rect {
        val textArea = Rect(area)
        val horizontalMargin = (area.width() * HORIZONTAL_MARGIN_RATIO)
            .coerceIn(MIN_HORIZONTAL_MARGIN, MAX_HORIZONTAL_MARGIN)
            .roundToInt()
        val verticalMargin = (area.height() * VERTICAL_MARGIN_RATIO)
            .coerceIn(MIN_VERTICAL_MARGIN, MAX_VERTICAL_MARGIN)
            .roundToInt()
        textArea.inset(horizontalMargin, verticalMargin)
        if (track != null && shouldShowTransportControls()) {
            val clearance = transportControlsReservedWidth(area).roundToInt()
            textArea.right = minOf(textArea.right, area.right - clearance)
        }
        return textArea
    }

    private fun fitMarriedButtonText(bounds: RectF) {
        var textSize = (bounds.height() * MARRIED_BUTTON_TEXT_HEIGHT_RATIO)
            .coerceIn(MIN_MARRIED_BUTTON_TEXT_SIZE, MAX_MARRIED_BUTTON_TEXT_SIZE)
        val maxWidth = bounds.width() - MARRIED_BUTTON_HORIZONTAL_PADDING * 2f
        while (textSize > MIN_MARRIED_BUTTON_TEXT_SIZE) {
            MARRIED_BUTTON_TEXT_PAINT.textSize = textSize
            if (MARRIED_BUTTON_TEXT_PAINT.measureText(MARRIED_BUTTON_TEXT) <= maxWidth) return
            textSize -= TEXT_SIZE_STEP
        }
        MARRIED_BUTTON_TEXT_PAINT.textSize = MIN_MARRIED_BUTTON_TEXT_SIZE
    }

    private fun lyricBounds(
        layout: List<String>,
        paint: Paint,
        textArea: Rect,
        firstBaseline: Float,
        lineHeight: Float
    ): RectF {
        val maxLineWidth = layout.maxOfOrNull { line -> paint.measureText(line) } ?: 0f
        val centerX = textArea.exactCenterX()
        val lastBaseline = firstBaseline + lineHeight * (layout.size - 1).coerceAtLeast(0)
        return RectF(
            centerX - maxLineWidth / 2f,
            firstBaseline + paint.ascent(),
            centerX + maxLineWidth / 2f,
            lastBaseline + paint.descent()
        ).apply {
            inset(-LYRIC_TAP_PADDING, -LYRIC_TAP_PADDING)
        }
    }

    private fun updateLyricTransition(trackKey: String?, targetText: String, nowElapsedMillis: Long) {
        if (trackKey != animatedTrackKey) {
            animatedTrackKey = trackKey
            displayedLyricText = targetText
            previousLyricText = null
            lyricTransitionStartedAtElapsedMillis = 0L
            return
        }

        val currentText = displayedLyricText
        if (currentText == null) {
            displayedLyricText = targetText
            return
        }
        if (currentText == targetText) return

        previousLyricText = currentText
        displayedLyricText = targetText
        lyricTransitionStartedAtElapsedMillis = nowElapsedMillis
    }

    private fun resetLyricTransition() {
        animatedTrackKey = null
        displayedLyricText = null
        previousLyricText = null
        lyricTransitionStartedAtElapsedMillis = 0L
    }

    private fun lyricTransitionProgress(nowElapsedMillis: Long): Float {
        val previousText = previousLyricText ?: return 1f
        if (previousText.isEmpty()) return 1f
        val elapsed = nowElapsedMillis - lyricTransitionStartedAtElapsedMillis
        return (elapsed.toFloat() / LYRIC_TRANSITION_MILLIS.toFloat()).coerceIn(0f, 1f)
    }

    private fun isLyricTransitionActive(nowElapsedMillis: Long): Boolean =
        previousLyricText != null && lyricTransitionProgress(nowElapsedMillis) < 1f

    private fun easeOutCubic(value: Float): Float {
        val inverse = 1f - value.coerceIn(0f, 1f)
        return 1f - inverse * inverse * inverse
    }

    private fun updateTicker(start: Long, end: Long) {
        val track = displayedTrack
        val fps = when {
            isLyricTransitionActive(frameTime) -> LyricsDisplaySettings.targetFps
            track == null || !track.isPlaying || track.playbackSpeed <= 0f -> 0
            drawingAnimation && !stationary -> LyricsDisplaySettings.targetFps
            drawingAnimation || (track.lyrics as? LyricsState.Found)?.synced == true ||
                (track.durationMillis != null && track.playbackPositionMillis != null) -> 10
            else -> 0
        }
        if (fps == 0) pacer.reset()
        else worker.postAtTime(ticker, pacer.next(start, end, fps))
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text

        val available = maxWidth - paint.measureText(ELLIPSIS)
        if (available <= 0f) return ELLIPSIS

        val count = paint.breakText(text, true, available, null)
        return text.take(count).trimEnd() + ELLIPSIS
    }

    private class FittedText(
        val text: String, val width: Float, val height: Float,
        val size: Float, val lines: List<String>
    )
    private val layouts = ArrayDeque<FittedText>(4)
    private val whitespace = Regex("\\s+")

    private fun fitText(text: String, paint: Paint, maxWidth: Float, maxHeight: Float): List<String> {
        for (index in layouts.indices) {
            val item = layouts[index]
            if (item.text == text && item.width == maxWidth && item.height == maxHeight) {
                paint.textSize = item.size
                return item.lines
            }
        }
        val lines = measureLines(text, paint, maxWidth, maxHeight)
        if (layouts.size >= 4) layouts.removeFirst()
        layouts.addLast(FittedText(text, maxWidth, maxHeight, paint.textSize, lines))
        return lines
    }

    private fun measureLines(
        text: String,
        paint: Paint,
        maxWidth: Float,
        maxHeight: Float
    ): List<String> {
        val words = text.trim().split(whitespace).filter { it.isNotBlank() }
        var size = MAX_TITLE_TEXT_SIZE
        while (size > MIN_TITLE_TEXT_SIZE) {
            paint.textSize = size
            val lines = wrapText(words, paint, maxWidth)
            if (lines.size <= MAX_LYRIC_LINES && lineHeight(paint) * lines.size <= maxHeight) {
                return lines
            }
            size -= TEXT_SIZE_STEP
        }

        paint.textSize = MIN_TITLE_TEXT_SIZE
        return clampToTwoLines(wrapText(words, paint, maxWidth), paint, maxWidth)
    }

    private fun wrapText(words: List<String>, paint: Paint, maxWidth: Float): List<String> {
        if (words.isEmpty()) return listOf("")

        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isBlank()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotBlank()) lines += current
                if (paint.measureText(word) <= maxWidth) {
                    current = word
                } else {
                    val broken = breakLongWord(word, paint, maxWidth)
                    lines.addAll(broken.dropLast(1))
                    current = broken.lastOrNull().orEmpty()
                }
            }
        }

        if (current.isNotBlank()) lines += current
        return lines
    }

    private fun clampToTwoLines(lines: List<String>, paint: Paint, maxWidth: Float): List<String> {
        if (lines.size <= MAX_LYRIC_LINES) return lines
        val secondLine = lines.drop(1).joinToString(" ")
        return listOf(lines.first(), ellipsize(secondLine, paint, maxWidth))
    }

    private fun breakLongWord(word: String, paint: Paint, maxWidth: Float): List<String> {
        val parts = mutableListOf<String>()
        var remaining = word
        while (remaining.isNotEmpty()) {
            val count = max(1, paint.breakText(remaining, true, maxWidth, null))
            parts += remaining.take(count)
            remaining = remaining.drop(count)
        }
        return parts
    }

    private fun lineHeight(paint: Paint): Float {
        val metrics = paint.fontMetrics
        return (metrics.descent - metrics.ascent) * LINE_SPACING_MULTIPLIER
    }

    private fun backgroundColor(): Int =
        if (LyricsDisplaySettings.lightMode) LIGHT_BACKGROUND_COLOR else DARK_BACKGROUND_COLOR

    private var palette = -1

    private fun configurePaints(onBrightDrop: Boolean = false) {
        val darkInk = onBrightDrop || (!drawingAnimation && LyricsDisplaySettings.lightMode)
        val desired = if (onBrightDrop) 2 else if (darkInk) 1 else 0
        if (palette == desired) return
        palette = desired
        configureTransportPaints(darkInk, onBrightDrop)
        if (darkInk) {
            TITLE_PAINT.apply {
                color = Color.BLACK
                shader = null
                clearShadowLayer()
            }
            META_PAINT.apply {
                color = Color.BLACK
                shader = null
                clearShadowLayer()
            }
            ICON_PAINT.apply {
                color = Color.BLACK
                clearShadowLayer()
            }
            PROGRESS_TRACK_PAINT.apply {
                color = if (onBrightDrop) DROP_PROGRESS_TRACK_COLOR else LIGHT_PROGRESS_TRACK_COLOR
                clearShadowLayer()
            }
            PROGRESS_FILL_PAINT.apply {
                color = Color.BLACK
                clearShadowLayer()
            }
        } else {
            TITLE_PAINT.apply {
                color = Color.WHITE
                shader = null
                setShadowLayer(8f, 0f, 2f, Color.BLACK)
            }
            META_PAINT.apply {
                color = Color.WHITE
                shader = null
                setShadowLayer(6f, 0f, 2f, Color.BLACK)
            }
            ICON_PAINT.apply {
                color = Color.WHITE
                setShadowLayer(6f, 0f, 2f, Color.BLACK)
            }
            PROGRESS_TRACK_PAINT.apply {
                color = DARK_PROGRESS_TRACK_COLOR
                clearShadowLayer()
            }
            PROGRESS_FILL_PAINT.apply {
                color = Color.WHITE
                setShadowLayer(4f, 0f, 1f, Color.BLACK)
            }
        }
    }

    private fun configureTransportPaints(darkInk: Boolean, onBrightDrop: Boolean) {
        if (darkInk) {
            TRANSPORT_BUTTON_PAINT.color = if (onBrightDrop) Color.TRANSPARENT else LIGHT_TRANSPORT_BUTTON_COLOR
            TRANSPORT_BUTTON_STROKE_PAINT.color = LIGHT_TRANSPORT_STROKE_COLOR
            TRANSPORT_ICON_FILL_PAINT.color = Color.BLACK
            TRANSPORT_ICON_STROKE_PAINT.color = Color.BLACK
        } else {
            TRANSPORT_BUTTON_PAINT.color = DARK_TRANSPORT_BUTTON_COLOR
            TRANSPORT_BUTTON_STROKE_PAINT.color = DARK_TRANSPORT_STROKE_COLOR
            TRANSPORT_ICON_FILL_PAINT.color = Color.WHITE
            TRANSPORT_ICON_STROKE_PAINT.color = Color.WHITE
        }
    }

    private fun shouldShowTransportControls(): Boolean {
        return LyricsDisplaySettings.shouldShowMediaControls()
    }

    private var gradient: Shader? = null
    private var gradientBase = 0
    private var gradientTint = 0
    private val gradientArea = Rect()

    private fun textGradient(colors: List<Int>?, area: Rect): Shader? {
        val tint = colors
            ?.takeIf { it.isNotEmpty() }
            ?.first()
            ?.let { subtleTextColor(it) }
            ?: return null

        val base = baseTextColor()
        val radius = area.width().coerceAtLeast(area.height()) * 1.15f

        if (gradientBase == base && gradientTint == tint && gradientArea == area) return gradient
        gradientBase = base
        gradientTint = tint
        gradientArea.set(area)
        gradient = RadialGradient(
            area.exactCenterX(),
            area.exactCenterY(),
            radius,
            intArrayOf(tint, base, tint),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        return gradient
    }

    private fun subtleTextColor(color: Int): Int =
        blend(baseTextColor(), color, ALBUM_TEXT_TINT_WEIGHT)

    private fun baseTextColor(): Int =
        if (LyricsDisplaySettings.lightMode) Color.BLACK else Color.WHITE

    private fun blend(base: Int, accent: Int, accentWeight: Float): Int {
        val baseWeight = 1f - accentWeight
        return Color.rgb(
            (Color.red(base) * baseWeight + Color.red(accent) * accentWeight)
                .roundToInt()
                .coerceIn(0, 255),
            (Color.green(base) * baseWeight + Color.green(accent) * accentWeight)
                .roundToInt()
                .coerceIn(0, 255),
            (Color.blue(base) * baseWeight + Color.blue(accent) * accentWeight)
                .roundToInt()
                .coerceIn(0, 255)
        )
    }

    companion object {
        private const val TAG = "LyricsSurfaceCallback"
        private const val DARK_BACKGROUND_COLOR = 0xFF0A0A0A.toInt()
        private const val LIGHT_BACKGROUND_COLOR = Color.WHITE
        private const val HORIZONTAL_MARGIN_RATIO = 0.08f
        private const val VERTICAL_MARGIN_RATIO = 0.12f
        private const val MIN_HORIZONTAL_MARGIN = 36f
        private const val MAX_HORIZONTAL_MARGIN = 88f
        private const val MIN_VERTICAL_MARGIN = 28f
        private const val MAX_VERTICAL_MARGIN = 80f
        private const val MAX_TITLE_TEXT_SIZE = 280f
        private const val MIN_TITLE_TEXT_SIZE = 34f
        private const val MAX_LYRIC_LINES = 2
        private const val TEXT_SIZE_STEP = 2f
        private const val FOOTER_TEXT_SIZE_HEIGHT_RATIO = 24f / 480f
        private const val FOOTER_TEXT_SIZE_MULTIPLIER = 1.5f
        private const val MIN_FOOTER_TEXT_SIZE = 16f
        private const val FOOTER_TEXT_REFERENCE_ASPECT_RATIO = 16f / 10f
        private const val MIN_FOOTER_TEXT_ASPECT_SCALE = 0.90f
        private const val MAX_FOOTER_TEXT_ASPECT_SCALE = 1.35f
        private const val LINE_SPACING_MULTIPLIER = 1.08f
        private const val MARRIED_BUTTON_TEXT = "Skip to the Good Part"
        private const val MARRIED_BUTTON_SIZE_MULTIPLIER = 1.5f
        private const val MARRIED_BUTTON_WIDTH_RATIO = 0.62f
        private const val MARRIED_BUTTON_HEIGHT_RATIO = 0.26f
        private const val MIN_MARRIED_BUTTON_WIDTH = 300f
        private const val MIN_MARRIED_BUTTON_HEIGHT = 96f
        private const val MAX_MARRIED_BUTTON_HEIGHT = 190f
        private const val MARRIED_BUTTON_RADIUS = 28f
        private const val MARRIED_BUTTON_OUTER_GLOW = 26f
        private const val MARRIED_BUTTON_INNER_GLOW = 12f
        private const val MARRIED_BUTTON_STROKE_WIDTH = 4f
        private const val MARRIED_BUTTON_TEXT_SHADOW_RADIUS = 7f
        private const val MARRIED_BUTTON_TEXT_HEIGHT_RATIO = 0.40f
        private const val MIN_MARRIED_BUTTON_TEXT_SIZE = 34f
        private const val MAX_MARRIED_BUTTON_TEXT_SIZE = 92f
        private const val MARRIED_BUTTON_HORIZONTAL_PADDING = 34f
        private const val LYRIC_TRANSITION_MILLIS = 700L
        private const val PREVIOUS_LYRIC_FADE_MULTIPLIER = 2.4f
        private const val PREVIOUS_LYRIC_DARKEN_WEIGHT = 0.72f
        private const val LYRIC_TRANSITION_OFFSET_RATIO = 0.035f
        private const val MIN_LYRIC_TRANSITION_OFFSET = 18f
        private const val MAX_LYRIC_TRANSITION_OFFSET = 34f
        private const val LYRIC_TAP_PADDING = 28f
        private const val FOOTER_BOTTOM_MARGIN = 18f
        private const val FOOTER_HORIZONTAL_MARGIN = 48f
        private const val DOWNLOAD_ICON_SIZE = 18f
        private const val DOWNLOAD_ICON_GAP = 8f
        private const val DOWNLOAD_ICON_STROKE = 2.6f
        private const val PROGRESS_HORIZONTAL_MARGIN = 64f
        private const val PROGRESS_BOTTOM_MARGIN = 7f
        private const val PROGRESS_TRACK_STROKE = 5f
        private const val PROGRESS_FILL_STROKE = 5f
        private const val CONTROL_MARGIN = 8f
        private const val TRANSPORT_BUTTON_GAP_RATIO = 0.24f
        private const val TRANSPORT_BUTTON_RADIUS_RATIO = 0.24f
        private const val TRANSPORT_TEXT_CLEARANCE = 24f
        private const val DARK_PROGRESS_TRACK_COLOR = 0xFF333333.toInt()
        private const val DROP_PROGRESS_TRACK_COLOR = 0x48000000
        private const val LIGHT_PROGRESS_TRACK_COLOR = 0xFFE0E0E0.toInt()
        private const val DARK_TRANSPORT_BUTTON_COLOR = 0xAA000000.toInt()
        private const val DARK_TRANSPORT_STROKE_COLOR = 0x88FFFFFF.toInt()
        private const val LIGHT_TRANSPORT_BUTTON_COLOR = 0xDDFFFFFF.toInt()
        private const val LIGHT_TRANSPORT_STROKE_COLOR = 0x88000000.toInt()
        private const val MARRIED_BUTTON_COLOR = 0xFF0F7A3A.toInt()
        private const val MARRIED_BUTTON_STROKE_COLOR = 0xFF86EFAC.toInt()
        private const val MARRIED_BUTTON_OUTER_GLOW_COLOR = 0x6634D399
        private const val MARRIED_BUTTON_INNER_GLOW_COLOR = 0x9916A34A.toInt()
        private const val ELLIPSIS = "..."
        private const val ALBUM_TEXT_TINT_WEIGHT = 0.50f
    }

    private val TITLE_PAINT = Paint().apply {
        color = Color.WHITE
        textSize = MAX_TITLE_TEXT_SIZE
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        isFakeBoldText = true
        setShadowLayer(8f, 0f, 2f, Color.BLACK)
    }

    private val META_PAINT = Paint().apply {
        color = Color.WHITE
        textSize = 24f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        isFakeBoldText = true
        setShadowLayer(6f, 0f, 2f, Color.BLACK)
    }

    private val ICON_PAINT = Paint().apply {
        color = Color.WHITE
        strokeWidth = DOWNLOAD_ICON_STROKE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isAntiAlias = true
        setShadowLayer(6f, 0f, 2f, Color.BLACK)
    }

    private val PROGRESS_TRACK_PAINT = Paint().apply {
        color = DARK_PROGRESS_TRACK_COLOR
        strokeWidth = PROGRESS_TRACK_STROKE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
    }

    private val PROGRESS_FILL_PAINT = Paint().apply {
        color = Color.WHITE
        strokeWidth = PROGRESS_FILL_STROKE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    private val TRANSPORT_BUTTON_PAINT = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val TRANSPORT_BUTTON_STROKE_PAINT = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
    }

    private val TRANSPORT_ICON_FILL_PAINT = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val TRANSPORT_ICON_STROKE_PAINT = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
    }

    private val MARRIED_BUTTON_PAINT = Paint().apply {
        color = MARRIED_BUTTON_COLOR
        style = Paint.Style.FILL
        isAntiAlias = true
        setShadowLayer(16f, 0f, 4f, Color.BLACK)
    }

    private val MARRIED_BUTTON_STROKE_PAINT = Paint().apply {
        color = MARRIED_BUTTON_STROKE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = MARRIED_BUTTON_STROKE_WIDTH
        isAntiAlias = true
    }

    private val MARRIED_BUTTON_OUTER_GLOW_PAINT = Paint().apply {
        color = MARRIED_BUTTON_OUTER_GLOW_COLOR
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val MARRIED_BUTTON_INNER_GLOW_PAINT = Paint().apply {
        color = MARRIED_BUTTON_INNER_GLOW_COLOR
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val MARRIED_BUTTON_TEXT_PAINT = Paint().apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        isFakeBoldText = true
        setShadowLayer(MARRIED_BUTTON_TEXT_SHADOW_RADIUS, 0f, 2f, MARRIED_BUTTON_STROKE_COLOR)
    }

    private data class TransportButton(
        val action: TransportAction,
        val bounds: RectF
    )

    private enum class TransportAction {
        Earlier,
        Later,
        Previous,
        PlayPause,
        Next
    }
}
