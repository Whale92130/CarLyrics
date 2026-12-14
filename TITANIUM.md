# Titanium parked animation experiment

Use only while parked. Start David Guetta's **Titanium (feat. Sia)** from
*Nothing But the Beat* (about 4:05). At 0:44 open CarLyrics → Menu →
**Titanium • parked preview**. Leave the track playing. Tap the lyrics to
cancel. The host checks parking at the menu click only. It does not report a
continuous parked state to this renderer.

The animation follows the existing media position from 0:45.900 to 1:16.950.
It stops at the end of that passage, on a mismatched recording, on surface
destruction, or after 90 seconds. The HUD publisher is unchanged. No audio
is bundled, recorded, or sent from the device. The experiment draws directly
on the existing navigation surface and is intended for sideloaded testing.

## Motion

Each word moves as a single piece of type. The opening impact reflects off
the steel lettering. The outline of NOTHING empties the phrase before LOSE
drops away. FIRE rises in red and orange, then the pair recedes on AWAY.
RICOCHET changes direction on successive beats. The margins close around AIM.

In the chorus, SHOOT crosses the frame and DOWN sinks. FALL drops beside
the refusal and stops on a solid line. That line opens into the title, where
a single cool reflection follows the sustained note. The renderer bundles
[Anton](app/src/main/assets/fonts/Anton-OFL.txt) under the SIL Open Font License.

## Timing and reproduction

The score in TitaniumFlow.kt uses a 126 BPM grid, vocal cues checked against
[the album preview](https://music.apple.com/us/album/titanium-feat-sia/693225996?i=693226464)
and [LRCLIB entry 370992](https://lrclib.net/api/get/370992). The sample's
start is estimated at 42.5 seconds in the full recording. Mastering and
projection latency can shift alignment. The second title extends beyond
the audio sample and uses the repeated phrase's timing. No live beat detection.

Run `./gradlew testDebugUnitTest assembleDebug` with SDK 36.1. Set
`FLOW_FRAMES` to an absolute output directory and use `--rerun-tasks`
to export 930 PNGs. The AndroidX test car host registers the real screen
and delivers a bitmap-backed 1024 × 576 surface to the callback under
Robolectric native graphics. Each frame seeks to its exact media time.
This checks rendering and seeking, not real-time throughput, vehicle
controls, host parking enforcement, or the Android Auto video encoder.
