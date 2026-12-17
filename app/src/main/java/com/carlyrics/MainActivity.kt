package com.carlyrics

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.isNotEmpty
import com.carlyrics.car.LyricsDisplaySettings
import com.carlyrics.lyrics.CachedLyricsEntry
import com.carlyrics.lyrics.CurrentLyric
import com.carlyrics.lyrics.LrcLibClient
import com.carlyrics.lyrics.LyricsSearchResult
import com.carlyrics.lyrics.LyricsCache
import com.carlyrics.lyrics.LyricsQuery
import com.carlyrics.lyrics.LyricsState
import com.carlyrics.media.MediaState
import com.carlyrics.media.MediaMonitorService
import com.carlyrics.web.BackSeatLyricsServer
import com.carlyrics.web.BackSeatLyricsSettings
import com.carlyrics.web.FirebaseLyricsPublisher
import com.google.android.material.R as MaterialR
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

private data class ManualSong(
    val title: String,
    val artist: String?
) {
    fun displayName(): String =
        listOfNotNull(title, artist).joinToString(" - ")
}

private data class ManualImportSummary(
    val total: Int,
    val saved: Int,
    val notFound: Int,
    val errors: Int
)

class MainActivity : AppCompatActivity() {

    private val lyricsCache by lazy { LyricsCache(applicationContext) }
    private val lyricsClient by lazy { LrcLibClient(lyricsCache) }
    private val importExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }
    private var importJob: Future<*>? = null
    private var listJob: Future<*>? = null
    private var listGeneration = 0
    private var frameRateSwitch: SwitchCompat? = null
    private val displayListener = LyricsDisplaySettings.Listener {
        runOnUiThread { frameRateSwitch?.isChecked = LyricsDisplaySettings.highFrameRate }
    }
    private var lyricSearchJob: Future<*>? = null
    private var listSearchText: String = ""
    private var showingDetail = false
    private var shareStatusRunnable: Runnable? = null

    private val backgroundColor: Int
        get() = themeColor(MaterialR.attr.colorSurface, FALLBACK_BACKGROUND_COLOR)
    private val cardColor: Int
        get() = themeColor(MaterialR.attr.colorSurfaceVariant, FALLBACK_CARD_COLOR)
    private val outlineColor: Int
        get() = themeColor(MaterialR.attr.colorOutline, FALLBACK_OUTLINE_COLOR)
    private val primaryTextColor: Int
        get() = themeColor(MaterialR.attr.colorOnSurface, FALLBACK_PRIMARY_TEXT_COLOR)
    private val secondaryTextColor: Int
        get() = themeColor(MaterialR.attr.colorOnSurfaceVariant, FALLBACK_SECONDARY_TEXT_COLOR)
    private val mutedTextColor: Int
        get() = blendColors(secondaryTextColor, backgroundColor, 0.82f)
    private val primaryButtonColor: Int
        get() = themeColor(MaterialR.attr.colorPrimaryContainer, FALLBACK_PRIMARY_BUTTON_COLOR)
    private val primaryButtonTextColor: Int
        get() = themeColor(MaterialR.attr.colorOnPrimaryContainer, FALLBACK_PRIMARY_BUTTON_TEXT_COLOR)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (showingDetail) {
                        cancelImport()
                        showList()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )
    }

    override fun onDestroy() {
        listJob?.cancel(true)
        cancelImport()
        cancelLyricsSearch()
        stopShareStatusUpdates()
        importExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!showingDetail) showList()
        LyricsDisplaySettings.observe(displayListener)
    }

    override fun onPause() {
        LyricsDisplaySettings.stopObserving(displayListener)
        frameRateSwitch = null
        super.onPause()
    }

    private fun showList() {
        showingDetail = false
        cancelLyricsSearch()
        stopShareStatusUpdates()

        val root = rootLayout()
        root.addView(
            header(
                "Downloaded Lyrics",
                actionText = "Refresh",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) { showList() }
        )
        root.addView(
            primaryButton("Import Manually") { showManualImport() },
            horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 10)
        )
        root.addView(
            primaryButton(notificationPermissionButtonText()) {
                openNotificationPermissionSettings()
            },
            horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 10)
        )
        val displays = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            fun addAction(label: String, action: (View) -> Unit) {
                val gap = if (isNotEmpty()) 8.dp() else 0
                addView(primaryButton(label, action).apply {
                    setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = gap
                })
            }
            addAction("Back-seat Lyrics") { showBackSeatLyrics() }
            addAction(getString(R.string.animation_preview)) {
                startActivity(Intent(this@MainActivity, AnimationPreviewActivity::class.java))
            }
        }
        root.addView(displays, horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 10))

        val frameRate = SwitchCompat(this).apply {
            setText(R.string.high_frame_rate)
            minHeight = 48.dp()
            isChecked = LyricsDisplaySettings.highFrameRate
            setOnCheckedChangeListener { _, enabled ->
                LyricsDisplaySettings.setHighFrameRateEnabled(enabled)
            }
        }
        frameRateSwitch = frameRate
        root.addView(frameRate, horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 10))
        setContentView(root)
        val generation = ++listGeneration
        listJob?.cancel(false)
        listJob = importExecutor.submit {
            val entries = lyricsCache.listEntries().filter { it.state is LyricsState.Found }
            mainHandler.post {
                if (!isDestroyed && generation == listGeneration && !showingDetail) populateList(root, entries)
            }
        }
    }

    private fun populateList(root: LinearLayout, entries: List<CachedLyricsEntry>) {
        if (entries.isEmpty()) {
            root.addView(
                storageSummary(entries, entries),
                horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 12)
            )
            root.addView(emptyState(), weightedContentParams())
        } else {
            val summaryText = storageSummary(entries, filterEntries(entries, listSearchText))
            val resultList = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20.dp(), 8.dp(), 20.dp(), 24.dp())
            }
            val searchInput = inputField("Search downloaded songs").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setText(listSearchText)
                setSelection(text.length)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int
                    ) = Unit

                    override fun onTextChanged(
                        s: CharSequence?,
                        start: Int,
                        before: Int,
                        count: Int
                    ) = Unit

                    override fun afterTextChanged(s: Editable?) {
                        listSearchText = s?.toString().orEmpty()
                        renderEntryList(entries, resultList, summaryText)
                    }
                })
            }

            root.addView(
                searchInput,
                horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 10)
            )
            root.addView(
                summaryText,
                horizontalMarginParams(topMarginDp = 0, bottomMarginDp = 12)
            )
            renderEntryList(entries, resultList, summaryText)

            val scrollView = ScrollView(this).apply {
                isFillViewport = true
                addView(
                    resultList,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            root.addView(scrollView, weightedContentParams())
        }
    }

    private fun notificationPermissionButtonText(): String =
        if (isNotificationListenerEnabled()) {
            "Notification Permission On"
        } else {
            "Enable Notification Permission"
        }

    private fun openNotificationPermissionSettings() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        Toast.makeText(
            this,
            "Enable notification access for Car Lyrics.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val monitorClassName = MediaMonitorService::class.java.name

        return enabledListeners
            .split(':')
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .any { component ->
                component.packageName == packageName &&
                    component.className == monitorClassName
            }
    }

    private fun showManualImport() {
        showingDetail = true
        stopShareStatusUpdates()
        val root = rootLayout()
        root.addView(
            header(
                "Import Songs",
                actionText = "Back",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) {
                cancelImport()
                showList()
            }
        )

        val songsInput = inputField("Song Name - Artist").apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = false
            minLines = 10
            gravity = Gravity.TOP
            setText(prefs.getString(PREF_PENDING_SONG_LIST, "").orEmpty())
        }
        val statusText = bodyText(
            "Ready",
            secondaryTextColor,
            topMarginDp = 16
        )
        val logText = TextView(this).apply {
            setTextColor(mutedTextColor)
            textSize = 13f
            setLineSpacing(4.dp().toFloat(), 1.0f)
        }
        val importButton = primaryButton("Start Import") {
            startManualImport(
                rawSongs = songsInput.text.toString(),
                button = it as Button,
                statusText = statusText,
                logText = logText
            )
        }

        val scrollView = ScrollView(this).apply {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(22.dp(), 10.dp(), 22.dp(), 32.dp())
                    addView(songsInput)
                    addView(importButton, topMarginParams(16))
                    addView(statusText)
                    addView(logText, topMarginParams(14))
                },
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(scrollView, weightedContentParams())
        setContentView(root)
    }

    private fun showBackSeatLyrics() {
        showingDetail = true
        stopShareStatusUpdates()

        val root = rootLayout()
        root.addView(
            header(
                "Back-seat Lyrics",
                actionText = "Back",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) { showList() }
        )

        val liveStatusText = bodyText(
            "",
            secondaryTextColor,
            topMarginDp = 0
        ).apply {
            maxLines = 4
        }
        val localStatusText = bodyText(
            "",
            secondaryTextColor,
            topMarginDp = 14
        ).apply {
            maxLines = 4
        }
        val urlText = TextView(this).apply {
            setTextColor(primaryTextColor)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextIsSelectable(true)
            setPadding(0, 10.dp(), 0, 8.dp())
        }
        val currentTrackText = bodyText(
            "",
            mutedTextColor,
            topMarginDp = 18
        ).apply {
            maxLines = 5
        }
        val liveSwitch = SwitchCompat(this).apply {
            isChecked = BackSeatLyricsSettings.liveSiteEnabled(this@MainActivity)
            setOnCheckedChangeListener { button, enabled ->
                if (!button.isPressed) return@setOnCheckedChangeListener
                BackSeatLyricsSettings.setLiveSiteEnabled(applicationContext, enabled)
                if (enabled) {
                    FirebaseLyricsPublisher.start(applicationContext)
                } else {
                    FirebaseLyricsPublisher.stop()
                }
                updateBackSeatLyricsViews(
                    liveStatusText,
                    localStatusText,
                    urlText,
                    currentTrackText,
                    liveSwitch = this,
                    localSwitch = null
                )
            }
        }
        val localSwitch = SwitchCompat(this).apply {
            isChecked = BackSeatLyricsSettings.localHostingEnabled(this@MainActivity)
            setOnCheckedChangeListener { button, enabled ->
                if (!button.isPressed) return@setOnCheckedChangeListener
                BackSeatLyricsSettings.setLocalHostingEnabled(applicationContext, enabled)
                if (enabled) {
                    BackSeatLyricsServer.start(applicationContext)
                } else {
                    BackSeatLyricsServer.stop()
                }
                mainHandler.postDelayed({
                    updateBackSeatLyricsViews(
                        liveStatusText,
                        localStatusText,
                        urlText,
                        currentTrackText,
                        liveSwitch,
                        this
                    )
                }, SERVER_STATUS_REFRESH_AFTER_TOGGLE_MILLIS)
            }
        }

        if (BackSeatLyricsSettings.liveSiteEnabled(this)) {
            FirebaseLyricsPublisher.start(applicationContext)
        }
        if (BackSeatLyricsSettings.localHostingEnabled(this)) {
            BackSeatLyricsServer.start(applicationContext)
        }

        val liveSwitchRow = switchRow(
            title = "Live website sync",
            subtitle = "Publish the current song and lyric timing to Firebase.",
            switch = liveSwitch
        )
        val localSwitchRow = switchRow(
            title = "Local hotspot hosting",
            subtitle = "Serve the local viewer from this phone.",
            switch = localSwitch
        )

        val helperText = bodyText(
            "Use Live website sync for the GitHub Pages viewer. Use Local hotspot hosting for passengers connected to this phone's hotspot.",
            secondaryTextColor,
            topMarginDp = 18
        ).apply {
            maxLines = 5
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22.dp(), 10.dp(), 22.dp(), 32.dp())
            addView(liveSwitchRow)
            addView(liveStatusText)
            addView(localSwitchRow, topMarginParams(18))
            addView(localStatusText)
            addView(urlText)
            addView(currentTrackText)
            addView(helperText)
        }

        root.addView(
            ScrollView(this).apply {
                addView(
                    content,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            },
            weightedContentParams()
        )
        setContentView(root)
        updateBackSeatLyricsViews(
            liveStatusText,
            localStatusText,
            urlText,
            currentTrackText,
            liveSwitch,
            localSwitch
        )
        startShareStatusUpdates(
            liveStatusText,
            localStatusText,
            urlText,
            currentTrackText,
            liveSwitch,
            localSwitch
        )
    }

    private fun updateBackSeatLyricsViews(
        liveStatusText: TextView,
        localStatusText: TextView,
        urlText: TextView,
        currentTrackText: TextView,
        liveSwitch: SwitchCompat?,
        localSwitch: SwitchCompat?
    ) {
        val liveEnabled = BackSeatLyricsSettings.liveSiteEnabled(this)
        val localEnabled = BackSeatLyricsSettings.localHostingEnabled(this)
        liveSwitch?.isChecked = liveEnabled
        localSwitch?.isChecked = localEnabled

        liveStatusText.text = if (liveEnabled) {
            "Live website sync is on. The GitHub Pages viewer can read this session from Firebase."
        } else {
            "Live website sync is off."
        }

        val error = BackSeatLyricsServer.lastError
        val running = BackSeatLyricsServer.isRunning
        val shareUrl = BackSeatLyricsServer.shareUrl()
        localStatusText.text = when {
            localEnabled && running -> "Local hotspot hosting is on."
            localEnabled && error != null -> "Local hosting stopped: $error"
            localEnabled -> "Starting local hotspot hosting..."
            else -> "Local hotspot hosting is off."
        }
        urlText.text = when {
            localEnabled && running && shareUrl != null -> shareUrl
            localEnabled && running -> "Waiting for local IP address"
            localEnabled -> "Starting local server"
            else -> "Local hosting off"
        }

        val track = MediaState.current
        currentTrackText.text = if (track == null) {
            "Current song: none"
        } else {
            val artist = track.artist?.let { " - $it" }.orEmpty()
            val lyric = CurrentLyric.textFor(
                track,
                SystemClock.elapsedRealtime()
            )
            "Current song: ${track.title}$artist\nCurrent lyric: $lyric"
        }
    }

    private fun startShareStatusUpdates(
        liveStatusText: TextView,
        localStatusText: TextView,
        urlText: TextView,
        currentTrackText: TextView,
        liveSwitch: SwitchCompat,
        localSwitch: SwitchCompat
    ) {
        val runnable = object : Runnable {
            override fun run() {
                updateBackSeatLyricsViews(
                    liveStatusText,
                    localStatusText,
                    urlText,
                    currentTrackText,
                    liveSwitch,
                    localSwitch
                )
                mainHandler.postDelayed(this, SERVER_STATUS_POLL_MILLIS)
            }
        }
        shareStatusRunnable = runnable
        mainHandler.postDelayed(runnable, SERVER_STATUS_POLL_MILLIS)
    }

    private fun stopShareStatusUpdates() {
        shareStatusRunnable?.let { runnable -> mainHandler.removeCallbacks(runnable) }
        shareStatusRunnable = null
    }

    private fun startManualImport(
        rawSongs: String,
        button: Button,
        statusText: TextView,
        logText: TextView
    ) {
        val songs = parseManualSongs(rawSongs)
        if (songs.isEmpty()) {
            statusText.text = "No songs to import"
            return
        }

        cancelImport()
        prefs.edit().putString(PREF_PENDING_SONG_LIST, rawSongs).apply()
        button.isEnabled = false
        statusText.text = "Importing..."
        logText.text = ""

        importJob = importExecutor.submit {
            try {
                val summary = importManualSongs(songs) { message ->
                    mainHandler.post {
                        appendLog(logText, message)
                        statusText.text = message
                    }
                }
                mainHandler.post {
                    statusText.text =
                        "Done: ${summary.saved}/${summary.total} saved, ${summary.notFound} not found, ${summary.errors} errors"
                    button.isEnabled = true
                }
            } catch (error: Exception) {
                if (Thread.currentThread().isInterrupted) return@submit
                mainHandler.post {
                    statusText.text = error.message ?: "Import failed"
                    button.isEnabled = true
                }
            }
        }
    }

    private fun cancelImport() {
        importJob?.cancel(true)
        importJob = null
    }

    private fun cancelLyricsSearch() {
        lyricSearchJob?.cancel(true)
        lyricSearchJob = null
    }

    private fun appendLog(logText: TextView, message: String) {
        val current = logText.text?.toString().orEmpty()
        logText.text = if (current.isBlank()) message else "$current\n$message"
    }

    private fun parseManualSongs(rawSongs: String): List<ManualSong> =
        rawSongs
            .lineSequence()
            .map { line -> line.trim() }
            .filter { line -> line.isNotEmpty() }
            .map { line ->
                val separator = line.lastIndexOf(" - ")
                if (separator >= 0) {
                    ManualSong(
                        title = line.substring(0, separator).trim(),
                        artist = line.substring(separator + 3).trim().takeIf { it.isNotEmpty() }
                    )
                } else {
                    ManualSong(title = line, artist = null)
                }
            }
            .filter { song -> song.title.isNotEmpty() }
            .toList()

    private fun importManualSongs(
        songs: List<ManualSong>,
        onProgress: (String) -> Unit
    ): ManualImportSummary {
        var saved = 0
        var notFound = 0
        var errors = 0

        for ((index, song) in songs.withIndex()) {
            if (Thread.currentThread().isInterrupted) break
            val label = song.displayName()
            onProgress("${index + 1}/${songs.size}: Searching $label")
            val result = lyricsClient.fetchLyrics(
                LyricsQuery(
                    trackName = song.title,
                    artistName = song.artist,
                    albumName = null,
                    durationSeconds = null
                )
            )
            val resultText = when (result) {
                is LyricsState.Found -> {
                    saved++
                    "saved ${result.lines.size} lines"
                }
                LyricsState.Instrumental -> {
                    saved++
                    "saved instrumental"
                }
                LyricsState.NotFound -> {
                    notFound++
                    "not found"
                }
                is LyricsState.Error -> {
                    errors++
                    "error: ${result.message}"
                }
                LyricsState.Loading -> "loading"
            }
            onProgress("${index + 1}/${songs.size}: $label - $resultText")
        }

        return ManualImportSummary(
            total = songs.size,
            saved = saved,
            notFound = notFound,
            errors = errors
        )
    }

    private fun showDetail(entry: CachedLyricsEntry) {
        showingDetail = true
        cancelLyricsSearch()
        stopShareStatusUpdates()
        val root = rootLayout()
        root.addView(
            header(
                "Lyrics",
                actionText = "Back",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) { showList() }
        )

        val scrollView = ScrollView(this).apply {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(22.dp(), 10.dp(), 22.dp(), 32.dp())
                    addView(titleText(entry.trackName, sizeSp = 24f))
                    entry.artistName?.let { artist ->
                        addView(bodyText(artist, secondaryTextColor, topMarginDp = 4))
                    }
                    addView(bodyText(detailMeta(entry), mutedTextColor, topMarginDp = 8))
                    addView(
                        primaryButton("Search Database") {
                            showLyricsSetSearch(entry)
                        },
                        topMarginParams(18)
                    )
                    addView(lyricsText(entry), topMarginParams(22))
                },
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(scrollView, weightedContentParams())
        setContentView(root)
    }

    private fun showLyricsSetSearch(
        entry: CachedLyricsEntry,
        initialTrackName: String = entry.trackName,
        initialArtistName: String? = entry.artistName
    ) {
        showingDetail = true
        cancelLyricsSearch()
        stopShareStatusUpdates()

        val root = rootLayout()
        root.addView(
            header(
                "Lyric Sets",
                actionText = "Back",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) {
                cancelLyricsSearch()
                showDetail(latestEntryFor(entry) ?: entry)
            }
        )

        val trackInput = inputField("Song title").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(initialTrackName)
        }
        val artistInput = inputField("Artist").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(initialArtistName.orEmpty())
        }
        val statusText = bodyText("", secondaryTextColor, topMarginDp = 14).apply {
            maxLines = 3
        }
        val resultList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val searchButton = primaryButton("Search Database") { view ->
            startLyricsSetSearch(
                entry = entry,
                trackName = trackInput.text.toString(),
                artistName = artistInput.text.toString(),
                button = view as Button,
                statusText = statusText,
                resultList = resultList
            )
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22.dp(), 10.dp(), 22.dp(), 32.dp())
            addView(trackInput)
            addView(artistInput, topMarginParams(10))
            addView(searchButton, topMarginParams(14))
            addView(statusText)
            addView(resultList, topMarginParams(14))
        }

        root.addView(
            ScrollView(this).apply {
                addView(
                    content,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            },
            weightedContentParams()
        )
        setContentView(root)

        startLyricsSetSearch(
            entry = entry,
            trackName = initialTrackName,
            artistName = initialArtistName.orEmpty(),
            button = searchButton,
            statusText = statusText,
            resultList = resultList
        )
    }

    private fun startLyricsSetSearch(
        entry: CachedLyricsEntry,
        trackName: String,
        artistName: String,
        button: Button,
        statusText: TextView,
        resultList: LinearLayout
    ) {
        val query = LyricsQuery(
            trackName = trackName.trim(),
            artistName = artistName.trim().takeIf { it.isNotEmpty() },
            albumName = entry.albumName,
            durationSeconds = entry.durationSeconds
        )
        if (query.trackName.isBlank()) {
            statusText.text = "Enter a song title"
            return
        }

        cancelLyricsSearch()
        button.isEnabled = false
        statusText.text = "Searching..."
        resultList.removeAllViews()

        lyricSearchJob = importExecutor.submit {
            try {
                val results = lyricsClient
                    .searchLyricsSets(query)
                    .filter { result -> result.state is LyricsState.Found }
                mainHandler.post {
                    button.isEnabled = true
                    renderLyricsSearchResults(entry, query, results, statusText, resultList)
                }
            } catch (error: Exception) {
                if (Thread.currentThread().isInterrupted) return@submit
                mainHandler.post {
                    button.isEnabled = true
                    statusText.text = error.message ?: "Search failed"
                }
            }
        }
    }

    private fun renderLyricsSearchResults(
        entry: CachedLyricsEntry,
        query: LyricsQuery,
        results: List<LyricsSearchResult>,
        statusText: TextView,
        resultList: LinearLayout
    ) {
        resultList.removeAllViews()
        statusText.text = if (results.isEmpty()) {
            "No lyric sets found"
        } else {
            "${results.size} lyric sets found"
        }

        results.forEach { result ->
            resultList.addView(lyricsSearchResultRow(entry, query, result))
        }
    }

    private fun lyricsSearchResultRow(
        entry: CachedLyricsEntry,
        query: LyricsQuery,
        result: LyricsSearchResult
    ): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = rounded(cardColor)
            setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
            setOnClickListener { showLyricsSetPreview(entry, query, result) }

            addView(titleText(result.trackName, sizeSp = 18f))
            result.artistName?.let { artist ->
                addView(bodyText(artist, secondaryTextColor, topMarginDp = 3))
            }
            addView(bodyText(lyricsSearchResultMeta(result), mutedTextColor, topMarginDp = 8))

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 10.dp()
            }
        }

    private fun showLyricsSetPreview(
        entry: CachedLyricsEntry,
        query: LyricsQuery,
        result: LyricsSearchResult
    ) {
        showingDetail = true
        cancelLyricsSearch()
        stopShareStatusUpdates()

        val root = rootLayout()
        root.addView(
            header(
                "Preview",
                actionText = "Back",
                topPaddingDp = LIST_HEADER_TOP_PADDING_DP
            ) {
                showLyricsSetSearch(entry, query.trackName, query.artistName)
            }
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22.dp(), 10.dp(), 22.dp(), 32.dp())
            addView(titleText(result.trackName, sizeSp = 24f))
            result.artistName?.let { artist ->
                addView(bodyText(artist, secondaryTextColor, topMarginDp = 4))
            }
            addView(bodyText(lyricsSearchResultMeta(result), mutedTextColor, topMarginDp = 8))
            addView(
                primaryButton("Use This Lyric Set") {
                    saveLyricsSearchResult(entry, result)
                },
                topMarginParams(18)
            )
            addView(lyricsSearchPreviewText(result), topMarginParams(22))
        }

        root.addView(
            ScrollView(this).apply {
                addView(
                    content,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            },
            weightedContentParams()
        )
        setContentView(root)
    }

    private fun saveLyricsSearchResult(entry: CachedLyricsEntry, result: LyricsSearchResult) {
        lyricsCache.put(entry.toLyricsQuery(), result.state)
        LyricsResync.request()
        Toast.makeText(this, "Lyric set saved", Toast.LENGTH_SHORT).show()
        showDetail(latestEntryFor(entry) ?: entry.copy(state = result.state))
    }

    private fun entryRow(entry: CachedLyricsEntry): View {
        val found = entry.state as LyricsState.Found
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = rounded(cardColor)
            setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
            setOnClickListener { showDetail(entry) }

            addView(titleText(entry.trackName, sizeSp = 18f))
            entry.artistName?.let { artist ->
                addView(bodyText(artist, secondaryTextColor, topMarginDp = 3))
            }
            addView(
                bodyText(
                    listOf(
                        if (found.synced) "Synced" else "Plain",
                        "${found.lines.size} lines",
                        formatStorage(entry.storageBytes),
                        "Saved ${savedDate(entry.cachedAtMillis)}"
                    ).joinToString(" | "),
                    mutedTextColor,
                    topMarginDp = 8
                )
            )
            addView(
                primaryButton("Search Database") {
                    showLyricsSetSearch(entry)
                },
                topMarginParams(10)
            )

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 10.dp()
            }
        }
    }

    private fun lyricsText(entry: CachedLyricsEntry): TextView {
        val found = entry.state as? LyricsState.Found
        val text = found
            ?.lines
            ?.joinToString(separator = "\n") { line -> line.text }
            .orEmpty()
        return TextView(this).apply {
            setTextColor(primaryTextColor)
            textSize = 20f
            setLineSpacing(8.dp().toFloat(), 1.0f)
            this.text = text
        }
    }

    private fun detailMeta(entry: CachedLyricsEntry): String {
        val found = entry.state as LyricsState.Found
        return listOfNotNull(
            if (found.synced) "Synced lyrics" else "Plain lyrics",
            entry.albumName,
            entry.durationSeconds?.let { duration -> formatDuration(duration) },
            "${found.lines.size} lines",
            formatStorage(entry.storageBytes),
            "Saved ${savedDate(entry.cachedAtMillis)}"
        ).joinToString(" | ")
    }

    private fun renderEntryList(
        entries: List<CachedLyricsEntry>,
        resultList: LinearLayout,
        summaryText: TextView
    ) {
        val filtered = filterEntries(entries, listSearchText)
        summaryText.text = storageSummaryText(entries, filtered)
        resultList.removeAllViews()

        if (filtered.isEmpty()) {
            resultList.addView(noMatchesState())
        } else {
            filtered.forEach { entry -> resultList.addView(entryRow(entry)) }
        }
    }

    private fun filterEntries(
        entries: List<CachedLyricsEntry>,
        rawQuery: String
    ): List<CachedLyricsEntry> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return entries

        return entries.filter { entry ->
            entry.trackName.contains(query, ignoreCase = true) ||
                entry.artistName.orEmpty().contains(query, ignoreCase = true) ||
                entry.albumName.orEmpty().contains(query, ignoreCase = true)
        }
    }

    private fun storageSummary(
        entries: List<CachedLyricsEntry>,
        visibleEntries: List<CachedLyricsEntry>
    ): TextView =
        TextView(this).apply {
            text = storageSummaryText(entries, visibleEntries)
            setTextColor(mutedTextColor)
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun storageSummaryText(
        entries: List<CachedLyricsEntry>,
        visibleEntries: List<CachedLyricsEntry>
    ): String {
        val totalBytes = entries.sumOf { entry -> entry.storageBytes }
        val songCount = if (visibleEntries.size == entries.size) {
            "${entries.size} songs"
        } else {
            "${visibleEntries.size} of ${entries.size} songs"
        }
        return "$songCount | ${formatStorage(totalBytes)} stored"
    }

    private fun noMatchesState(): TextView =
        TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(28.dp(), 28.dp(), 28.dp(), 28.dp())
            setTextColor(secondaryTextColor)
            textSize = 18f
            text = "No matching songs"
        }

    private fun lyricsSearchResultMeta(result: LyricsSearchResult): String {
        val found = result.state as? LyricsState.Found
        return listOfNotNull(
            when {
                found?.synced == true -> "Synced lyrics"
                found != null -> "Plain lyrics"
                else -> null
            },
            result.albumName,
            result.durationSeconds?.let { duration -> formatDuration(duration) },
            found?.lines?.size?.let { count -> "$count lines" },
            result.id?.let { id -> "LRCLIB #$id" }
        ).joinToString(" | ")
    }

    private fun lyricsSearchPreviewText(result: LyricsSearchResult): TextView {
        val found = result.state as? LyricsState.Found
        val text = found
            ?.lines
            ?.joinToString(separator = "\n") { line ->
                line.startMillis?.let { start -> "${formatLyricTimestamp(start)} ${line.text}" }
                    ?: line.text
            }
            .orEmpty()

        return TextView(this).apply {
            setTextColor(primaryTextColor)
            textSize = 20f
            setLineSpacing(8.dp().toFloat(), 1.0f)
            this.text = text
        }
    }

    private fun latestEntryFor(entry: CachedLyricsEntry): CachedLyricsEntry? =
        lyricsCache
            .listEntries()
            .firstOrNull { candidate -> candidate.sameSongAs(entry) }

    private fun CachedLyricsEntry.toLyricsQuery(): LyricsQuery =
        LyricsQuery(
            trackName = trackName,
            artistName = artistName,
            albumName = albumName,
            durationSeconds = durationSeconds
        )

    private fun CachedLyricsEntry.sameSongAs(other: CachedLyricsEntry): Boolean =
        trackName.equals(other.trackName, ignoreCase = true) &&
            artistName.orEmpty().equals(other.artistName.orEmpty(), ignoreCase = true)

    private fun rootLayout(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }

    private fun header(
        title: String,
        actionText: String,
        topPaddingDp: Int = DEFAULT_HEADER_TOP_PADDING_DP,
        action: () -> Unit
    ): LinearLayout =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(20.dp(), topPaddingDp.dp(), 16.dp(), 12.dp())

            addView(
                titleText(title, sizeSp = 26f),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                Button(context).apply {
                    text = actionText
                    isAllCaps = false
                    minHeight = 44.dp()
                    setTextColor(secondaryTextColor)
                    background = rounded(cardColor, radiusDp = 22)
                    setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
                    setOnClickListener { action() }
                }
            )
        }

    private fun primaryButton(text: String, onClick: (View) -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            minHeight = 52.dp()
            setTextColor(primaryButtonTextColor)
            background = rounded(
                primaryButtonColor,
                radiusDp = 26,
                strokeColor = primaryButtonColor
            )
            setPadding(20.dp(), 12.dp(), 20.dp(), 12.dp())
            setOnClickListener(onClick)
        }

    private fun switchRow(
        title: String,
        subtitle: String,
        switch: SwitchCompat
    ): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(cardColor)
            setPadding(14.dp(), 12.dp(), 12.dp(), 12.dp())

            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(titleText(title, sizeSp = 18f))
                    addView(
                        bodyText(subtitle, secondaryTextColor, topMarginDp = 4).apply {
                            maxLines = 3
                        }
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(switch)
        }

    private fun inputField(hint: String): EditText =
        EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            setTextColor(primaryTextColor)
            setHintTextColor(mutedTextColor)
            background = rounded(cardColor, radiusDp = 18)
            setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
        }

    private fun emptyState(): TextView =
        TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(28.dp(), 28.dp(), 28.dp(), 28.dp())
            setTextColor(secondaryTextColor)
            textSize = 18f
            text = "No downloaded lyrics yet"
        }

    private fun titleText(text: String, sizeSp: Float): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(primaryTextColor)
            textSize = sizeSp
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(2.dp().toFloat(), 1.0f)
        }

    private fun bodyText(text: String, color: Int, topMarginDp: Int): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(3.dp().toFloat(), 1.0f)
            layoutParams = topMarginParams(topMarginDp)
        }

    private fun topMarginParams(topMarginDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = topMarginDp.dp()
        }

    private fun horizontalMarginParams(
        topMarginDp: Int,
        bottomMarginDp: Int
    ): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = 20.dp()
            rightMargin = 20.dp()
            topMargin = topMarginDp.dp()
            bottomMargin = bottomMarginDp.dp()
        }

    private fun weightedContentParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )

    private fun rounded(
        color: Int,
        radiusDp: Int = 20,
        strokeColor: Int = outlineColor
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp.dp().toFloat()
            setStroke(1.dp(), strokeColor)
        }

    private fun selectableForeground() =
        TypedValue()
            .also { value ->
                theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
            }
            .let { value -> getDrawable(value.resourceId) }

    private fun savedDate(millis: Long): String =
        if (millis <= 0L) {
            "unknown"
        } else {
            DateFormat
                .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(millis))
        }

    private fun formatDuration(seconds: Long): String {
        val minutes = seconds / 60
        val remainingSeconds = seconds % 60
        return "%d:%02d".format(minutes, remainingSeconds)
    }

    private fun formatLyricTimestamp(millis: Long): String {
        val totalSeconds = millis / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val hundredths = (millis % 1_000L) / 10L
        return "[%d:%02d.%02d]".format(minutes, seconds, hundredths)
    }

    private fun formatStorage(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        return when {
            safeBytes < 1_024L -> "$safeBytes B"
            safeBytes < 1_024L * 1_024L -> "%.1f KB".format(safeBytes / 1_024.0)
            else -> "%.1f MB".format(safeBytes / (1_024.0 * 1_024.0))
        }
    }

    private fun themeColor(attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.resourceId != 0) {
            getColor(value.resourceId)
        } else {
            value.data
        }
    }

    private fun blendColors(foreground: Int, background: Int, foregroundWeight: Float): Int {
        val weight = foregroundWeight.coerceIn(0f, 1f)
        val backgroundWeight = 1f - weight
        return Color.rgb(
            (Color.red(foreground) * weight + Color.red(background) * backgroundWeight)
                .roundToInt()
                .coerceIn(0, 255),
            (Color.green(foreground) * weight + Color.green(background) * backgroundWeight)
                .roundToInt()
                .coerceIn(0, 255),
            (Color.blue(foreground) * weight + Color.blue(background) * backgroundWeight)
                .roundToInt()
                .coerceIn(0, 255)
        )
    }

    private fun Int.dp(): Int =
        (this * resources.displayMetrics.density).roundToInt()

    companion object {
        private val FALLBACK_BACKGROUND_COLOR = Color.rgb(18, 19, 23)
        private val FALLBACK_CARD_COLOR = Color.rgb(35, 37, 43)
        private val FALLBACK_OUTLINE_COLOR = Color.rgb(73, 76, 86)
        private val FALLBACK_PRIMARY_TEXT_COLOR = Color.rgb(246, 248, 250)
        private val FALLBACK_SECONDARY_TEXT_COLOR = Color.rgb(199, 204, 213)
        private val FALLBACK_PRIMARY_BUTTON_COLOR = Color.rgb(214, 227, 255)
        private val FALLBACK_PRIMARY_BUTTON_TEXT_COLOR = Color.rgb(26, 50, 82)
        private const val DEFAULT_HEADER_TOP_PADDING_DP = 18
        private const val LIST_HEADER_TOP_PADDING_DP = 44
        private const val SERVER_STATUS_POLL_MILLIS = 1_000L
        private const val SERVER_STATUS_REFRESH_AFTER_TOGGLE_MILLIS = 250L
        private const val PREFS_NAME = "manual_import"
        private const val PREF_PENDING_SONG_LIST = "pending_song_list"
    }
}

