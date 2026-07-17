# Firebase Android Setup

## Firebase config file

Place the Firebase Android config file at:

```text
app/google-services.json
```

Do not put it under `src/`, and do not edit the downloaded file. The Firebase Android app registered in that file must use:

```text
com.carlyrics
```

The app module still uses:

```kotlin
applicationId = "com.carlyrics"
```

## Gradle changes

Firebase is configured through the existing Gradle version catalog:

- Google Services Gradle plugin: `com.google.gms.google-services`, version `4.5.0`
- Firebase BoM: `com.google.firebase:firebase-bom:34.16.0`
- Firebase Auth: `com.google.firebase:firebase-auth`
- Firebase Realtime Database: `com.google.firebase:firebase-database`

Individual Firebase library versions are intentionally omitted because the BoM supplies them.

## Database paths

The Android app currently publishes to the fixed session ID:

```text
demo
```

Realtime Database paths:

```text
songs/{songId}
sessions/demo/state
sessions/demo/presence
```

`songs/{songId}` stores complete synced lyric lines for the current song. `sessions/demo/state` stores the playback anchor, style fields, and lyric offset. `sessions/demo/presence` stores the controller connection state.

## Authentication and rules

The app signs in with Firebase Anonymous Authentication:

```kotlin
FirebaseAuth.getInstance().signInAnonymously()
```

After sign-in, Logcat prints the controller UID with this tag:

```text
FirebaseLyricsPublisher
```

Look for:

```text
Firebase anonymous controller UID: ...
```

For production, enable Anonymous Auth in Firebase Console and add the printed UID to locked Realtime Database rules so only the controller phone can write `songs/*` and `sessions/demo/*`.

## App integration points

Firebase Realtime Database disk persistence is enabled once from:

```text
com.carlyrics.CarLyricsApplication
```

`FirebaseLyricsPublisher` is started from:

```text
com.carlyrics.media.MediaMonitorService.onListenerConnected()
```

The Back-seat Lyrics phone screen also exposes two switches:

```text
Live website sync
Local hotspot hosting
```

Those persisted settings live in:

```text
com.carlyrics.web.BackSeatLyricsSettings
```

`Live website sync` controls whether the long-lived media service starts `FirebaseLyricsPublisher`. `Local hotspot hosting` controls the existing `BackSeatLyricsServer` local viewer.

It is stopped from:

```text
com.carlyrics.media.MediaMonitorService.onListenerDisconnected()
com.carlyrics.media.MediaMonitorService.onDestroy()
```

Media and lyric updates come through the existing process-wide `MediaState` listener. The real play/pause value comes from the existing media controller callback flow in `MediaMonitorService`, specifically `PlaybackState.state == PlaybackState.STATE_PLAYING`, stored as `TrackInfo.isPlaying`.

Timed lyrics are mapped from the existing LRCLIB model:

```text
LyricsState.Found.lines: List<LyricLine>
LyricLine.startMillis
LyricLine.text
```

Only synced lyrics with timestamps are uploaded to `songs/{songId}`.

Back-seat lyric offset updates are connected through:

```text
BackSeatLyricsServer.observeOffsets(...)
BackSeatLyricsServer.lyricOffsetFor(...)
```

The existing local endpoints remain unchanged:

```text
/state
/offset
```

## Project assumptions

- `MediaMonitorService` is the long-lived component responsible for media-session state.
- `TrackInfo.estimatedPositionMillis(SystemClock.elapsedRealtime())` is the existing projection source for playback position.
- Firebase heartbeats are separate from the local back-seat server polling and run about every 10 seconds only while playback is active.
- During Firebase disconnection, heartbeat writes are skipped. On reconnect, the newest current state is published once instead of replaying missed heartbeat writes.
