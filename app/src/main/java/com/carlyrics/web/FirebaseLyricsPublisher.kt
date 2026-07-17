package com.carlyrics.web

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.carlyrics.car.LyricsDisplaySettings
import com.carlyrics.lyrics.LyricsState
import com.carlyrics.media.MediaState
import com.carlyrics.media.TrackInfo
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import java.security.MessageDigest

data class TimedLyricLine(
    val startTimeMs: Long,
    val text: String
)

object FirebaseLyricsPublisher {

    private const val TAG = "FirebaseLyricsPublisher"
    private const val SESSION_ID = "demo"
    private const val HEARTBEAT_MILLIS = 10_000L
    private const val DARK_TEXT_COLOR = 0xFFFFFFFF.toInt()
    private const val LIGHT_TEXT_COLOR = 0xFF000000.toInt()
    private const val OPAQUE_ALPHA = 0xFF000000.toInt()
    private const val ALBUM_GLOW_TINT_WEIGHT = 0.85f
    private const val ALBUM_GLOW_STRONG_ALPHA = 0.58f
    private const val ALBUM_GLOW_SOFT_ALPHA = 0.34f

    private val mainHandler = Handler(Looper.getMainLooper())
    private val uploadedSongSignatures = mutableMapOf<String, String>()

    private val mediaStateListener = MediaState.Listener { track ->
        mainHandler.post { updatePlayback(track) }
    }
    private val offsetListener = BackSeatLyricsServer.OffsetListener { track, offsetMillis ->
        mainHandler.post { handleOffsetChanged(track, offsetMillis) }
    }
    private val heartbeatRunnable = Runnable {
        publishHeartbeat()
    }

    private var started = false
    private var generation = 0
    private var auth: FirebaseAuth? = null
    private var database: FirebaseDatabase? = null
    private var songsRef: DatabaseReference? = null
    private var stateRef: DatabaseReference? = null
    private var presenceRef: DatabaseReference? = null
    private var connectedRef: DatabaseReference? = null
    private var serverTimeOffsetRef: DatabaseReference? = null
    private var connectedListener: ValueEventListener? = null
    private var serverTimeOffsetListener: ValueEventListener? = null
    private var controllerUid: String? = null
    private var connected = false
    private var serverTimeOffsetMs = 0L
    private var latestTrack: TrackInfo? = null
    private var latestLyricOffsetMs = 0L
    private var lastSentState: SentPlaybackState? = null

    fun start(context: Context) {
        val appContext = context.applicationContext
        mainHandler.post {
            BackSeatLyricsServer.initialize(appContext)
            if (started) return@post

            started = true
            generation += 1
            latestTrack = MediaState.current
            latestLyricOffsetMs = BackSeatLyricsServer.lyricOffsetFor(latestTrack)
            MediaState.observe(mediaStateListener)
            BackSeatLyricsServer.observeOffsets(offsetListener)
            authenticate(generation)
        }
    }

    fun stop() {
        mainHandler.post {
            if (!started) return@post

            started = false
            generation += 1
            mainHandler.removeCallbacks(heartbeatRunnable)
            MediaState.stopObserving(mediaStateListener)
            BackSeatLyricsServer.stopObservingOffsets(offsetListener)
            markPresenceOffline()
            removeDatabaseListeners()
            connected = false
            controllerUid = null
            auth = null
            database = null
            songsRef = null
            stateRef = null
            presenceRef = null
            lastSentState = null
        }
    }

    fun updateSong(track: TrackInfo, timedLines: List<TimedLyricLine>) {
        mainHandler.post {
            uploadSongIfNeeded(track, timedLines)
        }
    }

    fun updatePlayback(track: TrackInfo?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updatePlayback(track) }
            return
        }

        latestTrack = track
        latestLyricOffsetMs = BackSeatLyricsServer.lyricOffsetFor(track)
        val songUploaded = track?.let { uploadTimedLyricsIfAvailable(it) } == true
        publishPlayback(track, force = songUploaded)
        scheduleHeartbeatIfNeeded()
    }

    fun notifySeek(track: TrackInfo?) {
        mainHandler.post {
            latestTrack = track
            publishPlayback(track, force = true)
            scheduleHeartbeatIfNeeded()
        }
    }

    fun notifyOffsetChanged(track: TrackInfo?, lyricOffsetMs: Long) {
        mainHandler.post {
            latestLyricOffsetMs = lyricOffsetMs
            latestTrack = track ?: latestTrack
            publishPlayback(latestTrack, force = true)
            scheduleHeartbeatIfNeeded()
        }
    }

    private fun authenticate(expectedGeneration: Int) {
        val firebaseAuth = FirebaseAuth.getInstance()
        auth = firebaseAuth

        firebaseAuth.currentUser?.let { user ->
            onAuthenticated(expectedGeneration, user.uid)
            return
        }

        firebaseAuth.signInAnonymously()
            .addOnSuccessListener { result ->
                val uid = result.user?.uid
                if (uid == null) {
                    Log.w(TAG, "Anonymous Firebase authentication returned no user")
                    return@addOnSuccessListener
                }
                onAuthenticated(expectedGeneration, uid)
            }
            .addOnFailureListener { error ->
                if (isCurrentGeneration(expectedGeneration)) {
                    Log.w(TAG, "Anonymous Firebase authentication failed", error)
                }
            }
    }

    private fun onAuthenticated(expectedGeneration: Int, uid: String) {
        mainHandler.post {
            if (!isCurrentGeneration(expectedGeneration)) return@post

            controllerUid = uid
            Log.d(TAG, "Firebase anonymous controller UID: $uid")
            startDatabaseSync()
        }
    }

    private fun startDatabaseSync() {
        val firebaseDatabase = FirebaseDatabase.getInstance()
        database = firebaseDatabase
        songsRef = firebaseDatabase.getReference("songs")
        stateRef = firebaseDatabase.getReference("sessions").child(SESSION_ID).child("state")
        presenceRef = firebaseDatabase.getReference("sessions").child(SESSION_ID).child("presence")
        connectedRef = firebaseDatabase.getReference(".info/connected")
        serverTimeOffsetRef = firebaseDatabase.getReference(".info/serverTimeOffset")

        val connectedValueListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val isConnected = snapshot.getValue(Boolean::class.java) == true
                handleConnectionChanged(isConnected)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, ".info/connected listener cancelled: ${error.message}")
            }
        }
        val serverTimeValueListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val offset = snapshot.getValue(Long::class.java)
                    ?: snapshot.getValue(Double::class.java)?.toLong()
                    ?: return
                serverTimeOffsetMs = offset
                publishPlayback(latestTrack, force = true)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, ".info/serverTimeOffset listener cancelled: ${error.message}")
            }
        }

        connectedListener = connectedValueListener
        serverTimeOffsetListener = serverTimeValueListener
        connectedRef?.addValueEventListener(connectedValueListener)
        serverTimeOffsetRef?.addValueEventListener(serverTimeValueListener)
        scheduleHeartbeatIfNeeded()
    }

    private fun handleConnectionChanged(isConnected: Boolean) {
        connected = isConnected
        if (!isConnected) return

        registerOnlinePresence()
        latestTrack?.let { track -> uploadTimedLyricsIfAvailable(track) }
        publishPlayback(latestTrack, force = true)
    }

    private fun registerOnlinePresence() {
        val uid = controllerUid ?: return
        val presence = presenceRef ?: return
        val offlinePresence = mapOf<String, Any>(
            "connected" to false,
            "uid" to uid,
            "lastChangedAt" to ServerValue.TIMESTAMP
        )
        val onlinePresence = mapOf<String, Any>(
            "connected" to true,
            "uid" to uid,
            "lastChangedAt" to ServerValue.TIMESTAMP
        )

        presence.onDisconnect()
            .updateChildren(offlinePresence)
            .addOnCompleteListener { task ->
                if (!started) return@addOnCompleteListener
                if (!task.isSuccessful) {
                    Log.w(TAG, "Could not register Firebase presence onDisconnect", task.exception)
                    return@addOnCompleteListener
                }
                presence.updateChildren(onlinePresence)
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Could not mark Firebase presence online", error)
                    }
            }
    }

    private fun markPresenceOffline() {
        val uid = controllerUid
        val presence = presenceRef ?: return
        presence.onDisconnect().cancel()
        val offlinePresence = mutableMapOf<String, Any>(
            "connected" to false,
            "lastChangedAt" to ServerValue.TIMESTAMP
        )
        if (uid != null) offlinePresence["uid"] = uid

        presence.updateChildren(offlinePresence)
            .addOnFailureListener { error ->
                Log.w(TAG, "Could not mark Firebase presence offline", error)
            }
    }

    private fun removeDatabaseListeners() {
        connectedListener?.let { listener -> connectedRef?.removeEventListener(listener) }
        serverTimeOffsetListener?.let { listener ->
            serverTimeOffsetRef?.removeEventListener(listener)
        }
        connectedListener = null
        serverTimeOffsetListener = null
        connectedRef = null
        serverTimeOffsetRef = null
    }

    private fun handleOffsetChanged(track: TrackInfo?, offsetMillis: Long) {
        latestLyricOffsetMs = offsetMillis
        latestTrack = track ?: latestTrack
        publishPlayback(latestTrack, force = true)
        scheduleHeartbeatIfNeeded()
    }

    private fun uploadTimedLyricsIfAvailable(track: TrackInfo): Boolean {
        val timedLines = timedLinesFor(track)
        if (timedLines.isEmpty()) return false
        return uploadSongIfNeeded(track, timedLines)
    }

    private fun uploadSongIfNeeded(track: TrackInfo, timedLines: List<TimedLyricLine>): Boolean {
        if (!started || !connected) return false
        if (timedLines.isEmpty()) return false

        val songId = stableSongId(track)
        val signature = songSignature(track, timedLines)
        if (uploadedSongSignatures[songId] == signature) return false

        val songPayload = mutableMapOf<String, Any>(
            "songId" to songId,
            "title" to track.title,
            "artist" to track.artist.orEmpty(),
            "lines" to timedLines.map { line ->
                mapOf(
                    "startTimeMs" to line.startTimeMs,
                    "text" to line.text
                )
            }
        )
        track.durationMillis?.let { duration -> songPayload["durationMs"] = duration }

        uploadedSongSignatures[songId] = signature
        songsRef?.child(songId)
            ?.setValue(songPayload)
            ?.addOnFailureListener { error ->
                if (uploadedSongSignatures[songId] == signature) {
                    uploadedSongSignatures.remove(songId)
                }
                Log.w(TAG, "Could not upload Firebase song lyrics", error)
            }
        return true
    }

    private fun publishPlayback(track: TrackInfo?, force: Boolean = false) {
        if (!started || stateRef == null) return
        if (!connected) {
            return
        }

        val captureElapsedMillis = SystemClock.elapsedRealtime()
        val anchorServerTimeMs = System.currentTimeMillis() + serverTimeOffsetMs
        val durationMs = track?.durationMillis
        val positionMs = track
            ?.estimatedPositionMillis(captureElapsedMillis)
            ?.let { position -> clampPosition(position, durationMs) }
            ?: 0L
        val style = styleFor(track)
        val songId = track?.let(::stableSongId).orEmpty()
        val playbackSpeed = track?.playbackSpeed ?: 0f
        val payload = mutableMapOf<String, Any>(
            "songId" to songId,
            "title" to (track?.title ?: "No song playing"),
            "artist" to track?.artist.orEmpty(),
            "isPlaying" to (track?.isPlaying == true),
            "positionMs" to positionMs,
            "durationMs" to (durationMs ?: 0L),
            "playbackSpeed" to playbackSpeed.toDouble(),
            "lyricOffsetMs" to latestLyricOffsetMs,
            "anchorServerTimeMs" to anchorServerTimeMs,
            "updatedAt" to ServerValue.TIMESTAMP,
            "lightMode" to LyricsDisplaySettings.lightMode,
            "accentColor" to style.accentColor,
            "albumGlowStrong" to style.albumGlowStrong,
            "albumGlowSoft" to style.albumGlowSoft,
            "lyricsSavedOnDevice" to (track?.lyricsSavedOnDevice == true)
        )
        val sentState = SentPlaybackState(
            songId = songId,
            title = track?.title.orEmpty(),
            artist = track?.artist.orEmpty(),
            isPlaying = track?.isPlaying == true,
            positionMs = positionMs,
            durationMs = durationMs ?: 0L,
            playbackSpeed = playbackSpeed,
            lyricOffsetMs = latestLyricOffsetMs,
            lightMode = LyricsDisplaySettings.lightMode,
            accentColor = style.accentColor,
            albumGlowStrong = style.albumGlowStrong,
            albumGlowSoft = style.albumGlowSoft,
            lyricsSavedOnDevice = track?.lyricsSavedOnDevice == true,
            lyricsSignature = track?.let(::lyricsSignature).orEmpty()
        )

        if (!force && sentState == lastSentState) return

        lastSentState = sentState
        stateRef?.setValue(payload)
            ?.addOnFailureListener { error ->
                lastSentState = null
                Log.w(TAG, "Could not upload Firebase playback state", error)
            }
    }

    private fun scheduleHeartbeatIfNeeded() {
        mainHandler.removeCallbacks(heartbeatRunnable)

        if (!started || stateRef == null || latestTrack?.isPlaying != true) return
        mainHandler.postDelayed(heartbeatRunnable, HEARTBEAT_MILLIS)
    }

    private fun publishHeartbeat() {
        if (!started) return
        val track = latestTrack
        if (track?.isPlaying == true) {
            uploadTimedLyricsIfAvailable(track)
            publishPlayback(track, force = true)
            scheduleHeartbeatIfNeeded()
        }
    }

    private fun timedLinesFor(track: TrackInfo): List<TimedLyricLine> {
        val lyrics = track.lyrics as? LyricsState.Found ?: return emptyList()
        if (!lyrics.synced) return emptyList()

        return lyrics.lines.mapNotNull { line ->
            val startMillis = line.startMillis ?: return@mapNotNull null
            TimedLyricLine(startTimeMs = startMillis, text = line.text)
        }
    }

    private fun stableSongId(track: TrackInfo): String {
        val durationSeconds = track.durationMillis
            ?.let { durationMs -> ((durationMs + 500L) / 1_000L).toString() }
            .orEmpty()
        return sha256(
            listOf(
                normalize(track.title),
                normalize(track.artist),
                durationSeconds
            ).joinToString("|")
        )
    }

    private fun songSignature(track: TrackInfo, timedLines: List<TimedLyricLine>): String =
        sha256(
            buildString {
                append(stableSongId(track))
                append('|')
                append(normalize(track.title))
                append('|')
                append(normalize(track.artist))
                append('|')
                append(track.durationMillis ?: 0L)
                timedLines.forEach { line ->
                    append('|')
                    append(line.startTimeMs)
                    append(':')
                    append(line.text)
                }
            }
        )

    private fun lyricsSignature(track: TrackInfo): String =
        when (val lyrics = track.lyrics) {
            is LyricsState.Found -> {
                val timedLines = timedLinesFor(track)
                if (timedLines.isNotEmpty()) {
                    songSignature(track, timedLines)
                } else {
                    "plain:${lyrics.lines.size}:${lyrics.synced}"
                }
            }
            else -> lyrics.javaClass.simpleName
        }

    private fun styleFor(track: TrackInfo?): PlaybackStyle {
        val albumColor = track?.albumColors?.firstOrNull()
        val albumTint = albumColor?.let {
            albumGlowTint(it, LyricsDisplaySettings.lightMode)
        }
        return PlaybackStyle(
            accentColor = albumColor?.let(::cssColor).orEmpty().ifEmpty { "#ffffff" },
            albumGlowStrong = albumTint?.let { cssRgba(it, ALBUM_GLOW_STRONG_ALPHA) }
                ?: "rgba(255, 255, 255, 0.58)",
            albumGlowSoft = albumTint?.let { cssRgba(it, ALBUM_GLOW_SOFT_ALPHA) }
                ?: "rgba(255, 255, 255, 0.34)"
        )
    }

    private fun clampPosition(positionMs: Long, durationMs: Long?): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        return durationMs?.takeIf { it > 0L }?.let { duration ->
            nonNegative.coerceAtMost(duration)
        } ?: nonNegative
    }

    private fun normalize(value: String?): String =
        value
            ?.trim()
            ?.lowercase()
            ?.replace(Regex("\\s+"), " ")
            .orEmpty()

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun cssColor(color: Int): String =
        "#%06X".format(color and 0x00FFFFFF)

    private fun cssRgba(color: Int, alpha: Float): String =
        "rgba(${channel(color, 16)}, ${channel(color, 8)}, ${channel(color, 0)}, ${alpha.coerceIn(0f, 1f)})"

    private fun albumGlowTint(color: Int, lightMode: Boolean): Int {
        val base = if (lightMode) LIGHT_TEXT_COLOR else DARK_TEXT_COLOR
        return blend(base, color, ALBUM_GLOW_TINT_WEIGHT)
    }

    private fun blend(base: Int, accent: Int, accentWeight: Float): Int {
        val baseWeight = 1f - accentWeight
        val red = (channel(base, 16) * baseWeight + channel(accent, 16) * accentWeight)
            .toInt()
            .coerceIn(0, 255)
        val green = (channel(base, 8) * baseWeight + channel(accent, 8) * accentWeight)
            .toInt()
            .coerceIn(0, 255)
        val blue = (channel(base, 0) * baseWeight + channel(accent, 0) * accentWeight)
            .toInt()
            .coerceIn(0, 255)
        return OPAQUE_ALPHA or (red shl 16) or (green shl 8) or blue
    }

    private fun channel(color: Int, shift: Int): Int =
        color ushr shift and 0xFF

    private fun isCurrentGeneration(expectedGeneration: Int): Boolean =
        started && generation == expectedGeneration

    private data class PlaybackStyle(
        val accentColor: String,
        val albumGlowStrong: String,
        val albumGlowSoft: String
    )

    private data class SentPlaybackState(
        val songId: String,
        val title: String,
        val artist: String,
        val isPlaying: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val playbackSpeed: Float,
        val lyricOffsetMs: Long,
        val lightMode: Boolean,
        val accentColor: String,
        val albumGlowStrong: String,
        val albumGlowSoft: String,
        val lyricsSavedOnDevice: Boolean,
        val lyricsSignature: String
    )
}
