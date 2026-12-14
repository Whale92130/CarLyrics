# Titanium parked animation experiment

While parked, cue David Guetta's **Titanium (feat. Sia)** from *Nothing But the Beat*
(about 4:05). In CarLyrics open Menu → **Titanium • parked preview**. Play
from the start or seek to any part of the song. Tap the lyrics to exit.

The host checks parking at the menu click only. It doesn't report a continuous
parked state to this renderer. Stop the preview before moving. This sideloaded
experiment uses the existing navigation surface. The HUD publisher is unchanged.

The animation follows the media position, including pause and seek. It ends at
4:05.134 or the reported track end, whichever comes first. It also stops on a
mismatched track, missing position, surface destruction or a 5:05 wall-clock
timeout. No audio is bundled, captured or sent from the device.

## Motion and timing

Each cue positions two neighbouring compositions on a shared moving canvas.
The view pulls back to show both phrases on either side of a thin divider. Supporting words
move into headers while the accented word grows. The instrumental passages
use a ribbon drawn from curves on the same 126 BPM grid.

| Start | Passage | Motion |
| --- | --- | --- |
| 0:00 | Intro | Curves open around the title and artist |
| 0:16 | Verse 1 | Loud expands, quiet recedes, the baseline rises on UP |
| 0:46 and 2:02 | Build | A cool reflection, red rising FIRE and margins closing on AIM |
| 1:02 and 2:18 | Chorus | SHOOT launches, DOWN sinks and the line catches FALL before opening into TITANIUM |
| 1:32 | Verse 2 | A cut separates the words, GHOST leaves a faint outline and BREAK splits in two |
| 2:49 | Bridge | Heavy type, accelerating RUN and a reflection crossing GLASS |
| 3:04 | Final choruses | Alternating title treatments and vertical transitions |
| 3:46 | Final title | The ribbon resolves to a single line and fades |

The score in TitaniumFlow.kt was timed for a 245.134-second recording of the
album track. Initial line estimates from [LRCLIB](https://lrclib.net/api/get/370992)
were adjusted against the supplied audio. Waveform correlation places the
[album preview](https://music.apple.com/us/album/titanium-feat-sia/693225996?i=693226464)
at 43.016 seconds. The second chorus repeats 76.19 seconds after the first.
Some words anticipate the vocal so the moving text lands on the syllable.
Playback latency and different masters can shift alignment. The app doesn't
run beat detection. [Anton](app/src/main/assets/fonts/Anton-OFL.txt) is bundled
under the SIL Open Font License.

## Reproduce the render

Run `bash gradlew testDebugUnitTest assembleDebug` with SDK 36.1.
To export a silent 1024 × 576 video, install FFmpeg with libx264, choose a
new output file and run the following on Linux.

```sh
FLOW_VIDEO="$PWD/titanium.mp4" bash gradlew testDebugUnitTest \
  --tests '*TitaniumFlowTest.renderOnCarHost' --rerun-tasks
```

The AndroidX test car host registers the real screen and delivers a bitmap-backed
surface to its callback under Robolectric native graphics. It seeks through
7,355 frames at 30 fps. This checks rendering, playback state, seeking and
exit behaviour. It doesn't exercise the Android Auto Desktop Head Unit,
real-time frame throughput, vehicle controls, parking enforcement or the
projection encoder.
