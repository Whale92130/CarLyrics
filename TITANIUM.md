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

## Scrolling and color

The active line sits between a dim previous line and a preview of the next
phrase. Short lines move up over 760 ms. Longer lines follow a horizontal
path timed to the vocal, with feathered margins and whole words in the
preview. Emphasized words such as TITANIUM, BULLETPROOF and FIRE are
capitalized. The recorded vocal cuts off earlier at the drops, so the
first instrumental takes over at 1:16.769.

Each word is drawn as a whole. A soft edge advances through the text using
the font's measured glyph widths. White marks ordinary words. Warm colors
highlight intensity, blue marks the title and violet carries quieter phrases.
Selected words glow for up to 1.05 seconds after their vocal ends. The layout
uses [Manrope ExtraBold](app/src/main/assets/fonts/Manrope-OFL.txt) under
the SIL Open Font License.

## Timing

TitaniumScore.kt holds the word timings for the supplied 245.134-second
album mix. Initial estimates from [LRCLIB](https://lrclib.net/api/get/370992)
were adjusted by listening to the recording. Mark entries place a syllable
boundary at a letter count and a millisecond offset from the word onset.
The renderer interpolates between these points. Timings are hand estimates,
so different releases and display latency may shift alignment.

TitaniumFlow.kt derives the scroll, highlight and afterglow directly from
playback position. Pausing holds the same frame. Seeking reconstructs the
frame immediately. The renderer doesn't need a microphone or live analysis.

## Instrumentals

TitaniumBreaks.kt shows a mirrored spectrum in pauses of three seconds or
longer. The title and artist stay visible during the opening. Three numbers
replace the middle of the spectrum before the next vocal. Each number lasts
one beat at 126 BPM. The last digit fades just before the vocal so
the words are readable at their onset. The outro has no count-in.

The bundled `titanium.levels` file contains 19 unsigned intensity values
every 40 ms from 38 Hz to 7.7 kHz. Playback time selects the two nearest
samples and the renderer interpolates them. The asset is specific to the
album mix. To regenerate it with NumPy and FFmpeg, run the following
from the repository root with the original recording.

```sh
python3 tools/titanium_levels.py "/path/to/Titanium (feat. Sia).mp3"
```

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
