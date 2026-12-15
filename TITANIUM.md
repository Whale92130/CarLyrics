# Automatic Titanium lyrics

Titanium is the reference score in the [shared song catalog](ANIMATIONS.md).

While parked, open the normal CarLyrics display and play David Guetta's
**Titanium (feat. Sia)** from *Nothing But the Beat* (about 4:05). The
animation replaces the center lyrics automatically, including if you open
CarLyrics mid-song. Playback controls, when enabled, and progress stay
available. The title and artist appear in the opening and closing cards
and in the usual footer between them. The HUD is unchanged.

The song match checks the title, artist credit and reported duration
(4:03–4:07). The animation follows the player's playback position on
pause, seek and replay. Unmatched tracks, unavailable timing and the end of
the recording restore the standard display. The animation runs until
4:05.134 or the reported end, whichever comes first. No audio is bundled,
captured or sent from the device.

Use this sideloaded experiment only while parked. The navigation surface
has no continuous parking check. Automatic selection runs without a
parked-only menu tap. **Menu → Animated lyrics** switches back to ordinary
lyrics immediately. Like the other display toggles, the setting is held
in memory and defaults to on when the process starts.

## Phone preview

Open **Animated lyrics** beside **Back-seat Lyrics** and select Titanium for the demo. If the album track
is active with timing available, the preview follows it. Otherwise it starts
a silent demo. Use **Follow music player** to switch modes. The demo has its
own pause, seek and replay controls and never changes music playback.
The preview shows the animation without the car host's controls or footer.

On Android Auto, **Fix Lyrics** fetches the standard lyrics again. The
animation always uses the bundled score. **Recenter / Resync Lyrics** reads
the player's position again and resets light mode, cluster instructions and
the media control layout. It leaves the animation switch unchanged.

## Wide displays

The animation measures the visible area Android Auto assigns to CarLyrics.
It leaves the system bars and host insets alone. The lyrics use the width
beside the optional playback buttons on the right. Tap the bottom-right corner to adjust timing. The opening and closing credits can also
use the space normally occupied by the footer.

For a G30 5 Series with iDrive 6, the [display profiles](https://github.com/herrbimmer/IDEmu/blob/b6bb8087b423184a814d82c1344d4a5c8d931310/idemu/catalog.py#L49-L54)
include 1440 × 540 and 1280 × 480 (both 8:3). A projection adapter may
provide a smaller area. The same layout works from the supplied dimensions
without assuming a particular vehicle or scaling the letters sideways.

The edge fade occupies only the outer 3% on each side. The renderer uses
the bundled font and each word's timing to limit travel so the word being
sung stays visible from onset through release. Surrounding lines fit as
complete phrases. The waveform stays circular as the display changes width.

## Scrolling and color

The active line sits between a dim previous line and a preview of the next
phrase. Short lines move up over 760 ms. Longer lines follow a horizontal
path timed to the vocal, with feathered margins and whole words in the
preview. Emphasized words such as TITANIUM, BULLETPROOF and FIRE are
capitalized. The recorded vocal cuts off earlier at the drops, so the
first instrumental takes over at 1:16.769.

Each word is drawn as a whole. A soft edge advances through the text using
the font's measured glyph widths. The red and white *Nothing But the Beat* palette uses crimson for the title,
coral for intensity and silver for quieter phrases.
At 1:16.769, 2:32.959 and 3:33.912, a silver rim leads a coral circle
across the full app surface. Lyrics, waveform, player controls, title,
artist and progress switch to dark ink inside the circle and return to
their usual colors as it contracts. The first and third drops have long
enough vocal gaps for the waveform.

The layout uses [Manrope ExtraBold](app/src/main/assets/fonts/Manrope-OFL.txt) under
the SIL Open Font License.

## Timing

`app/src/main/assets/animations/titanium/lines.json` holds the word timings for the supplied 245.134-second
album mix. Initial estimates from [LRCLIB](https://lrclib.net/api/get/370992)
were adjusted by listening to the recording. Mark entries place a syllable
boundary at a letter count and a millisecond offset from the word onset.
The renderer interpolates between these points. Timings are hand estimates,
so different releases and display latency may shift alignment. For the
verified 244.620-second copy, the player clock advances by 514 ms to
account for missing leading silence.

LyricFlow.kt derives scrolling and highlighting directly from
playback position. Pausing holds the same frame. Seeking reconstructs the
frame immediately. The renderer doesn't need a microphone or live analysis.

## Instrumentals

The phone and car show the circular waveform only in vocal gaps of at least 8 seconds.
Bass pulses expand the ring and the remaining frequencies shape its contours.
Shorter pauses hold the last sung line until it scrolls into
the next one. In this recording, the opening, the breaks at 1:16.769 and
3:33.912, and the outro qualify. The title and artist still appear during the opening.

Before vocals resume after a long gap, the center of the spectrum counts
down **3 → 2 → 1**. Each number gets one second of playback time, ending
exactly at the next vocal. The outro has no count-in.

The bundled `titanium.levels` file contains 19 unsigned intensity values
every 40 ms from 38 Hz to 7.7 kHz. Playback time selects the two nearest
samples and the renderer interpolates them. The asset is specific to the
album mix. To regenerate it with NumPy and FFmpeg, run the following
from the repository root with the original recording.

```sh
python3 .agents/skills/animate-lyrics/scripts/prepare.py "/path/to/Titanium (feat. Sia).mp3" --id titanium --output /tmp/titanium-work
```

## Reproduce the render

Run `bash gradlew testDebugUnitTest assembleDebug` with SDK 36.1.
Set `FLOW_FRAMES` to an existing writable folder when running the tests
to save PNGs of the phone preview and simulated 800 × 360, 1440 × 540, 1280 × 480
and inset 1248 × 444 and 1840 × 640 car layouts. Use `--rerun-tasks` if already up to date.
To export a silent 1024 × 576 video, install FFmpeg with libx264, choose a
new output file and run the following on Linux.

```sh
FLOW_SONG=titanium FLOW_VIDEO=/tmp/titanium.mp4 bash gradlew testDebugUnitTest \
  --tests '*SongRenderTest.renderOnCarHost' --rerun-tasks
```

The AndroidX test car host registers the real screen and delivers a bitmap-backed
surface to its callback under Robolectric native graphics. It seeks through
7,355 frames at 30 fps. This checks rendering, playback state, seeking and
exit behaviour. It doesn't exercise the Android Auto Desktop Head Unit,
real-time frame throughput, vehicle controls, parking enforcement or the
projection encoder.
