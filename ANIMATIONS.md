# Song animations in CarLyrics

Open this branch in Codex, attach the full recording or an accessible Drive file, and ask for the skill by name. Include the title, artist and edition if the player reports them differently. Timed lyrics help, especially for held notes.

> $animate-lyrics Use this recording, make a full synced preview and add it to CarLyrics. Test the APK and push to experiment/titanium-flow. Leave main untouched.

The [skill](.agents/skills/animate-lyrics/SKILL.md) prepares the spectrum, guides vocal alignment, checks cues, installs the song and renders a video. Review vocal timing against the supplied audio. The spectrum contains no word timings. Keep audio and previews outside the repository.

## Adding one song

Use Python 3, NumPy, FFmpeg with libx264, ffprobe, the project JDK and Android SDK 36.1. Run these commands from the checkout root. Use a fresh output path and a unique lowercase song ID.

```sh
skill=.agents/skills/animate-lyrics/scripts
python3 "$skill/prepare.py" /path/to/recording.mp3 --id artist-title-mix --output /tmp/my-song
```

Choose a palette from the recording’s artwork and related visual references. The optional
`palette` object in `song.json` overrides any of the six named cue colors with opaque
`#RRGGBB` values. ICE and SUN also color the two sides of the circular waveform.
The waveform follows the bass and frequency bands only during vocal gaps of
at least 15 seconds. Shorter pauses hold the last sung line. Older songs retain default
colors for unspecified roles. For example, a yellow and blue soundtrack can use

```json
{"palette":{"WHITE":"#E2F6FF","ICE":"#25CEFF","SUN":"#FCEE09","ROSE":"#FCEE09","VIOLET":"#60ACFF","FIRE":"#FFE316"}}
```

For a strong beat drop, the optional `spark` object defines a bright circular
fill, a leading rim and a dark emphasis color for lyrics inside the circle.
Each `windows_ms` pair runs from the bass impact to the musical release in
milliseconds. Allow 460 ms for expansion and 640 ms for contraction. Leave
out `spark` for ordinary songs. The first drop in *I Really Want to Stay at Your House* uses

```json
{"spark":{"fill":"SUN","rim":"ICE","emphasis":"#092467","windows_ms":[[61680,92400]]}}
```

If a verified copy differs only by missing silence at the start, set
`trimmed_duration_ms` to its exact duration. Only that reported duration
advances the lyric clock by the difference. Check the audio at the start,
middle and end before enabling this adjustment.

Review the generated /tmp/my-song/song.json and fill in the lines array. Each line has non-overlapping words with absolute integer start and end milliseconds. Use an optional pan window inside the line. Each mark gives a Unicode character count and a millisecond offset from the word's onset. The last syllable ends at the word's end. A short example follows.

```json
{
  "words": [
    {"text": "Night", "start": 5200, "end": 5600},
    {"text": "RISING", "start": 5640, "end": 6760, "color": "ICE", "marks": [[3, 460]]}
  ]
}
```

The display uses the title and artist fields. Optional title_aliases and artist_aliases are arrays of alternate player credits. Matching ignores case, common punctuation, feature-credit abbreviations and trailing lossless labels. Duration must fall within two seconds of the recording unless min_duration_ms and max_duration_ms are supplied. Avoid aliases that mask a remix or live version.

```sh
python3 "$skill/check_score.py" /tmp/my-song/song.json --install
bash gradlew testDebugUnitTest assembleDebug
python3 "$skill/render.py" artist-title-mix /path/to/recording.mp3 /tmp/my-song/preview.mp4
```

Omit --install for validation alone. Use --replace only when intentionally updating a song. For retiming, combine the installed track.json fields with the array from lines.json under the key lines, and put the existing levels file alongside that working song.json.

## How playback works

Each folder in [animations](app/src/main/assets/animations) holds track.json, lines.json and one .levels file. The catalog reads the metadata first and loads the selected score and spectrum on demand. Additions need a new app build. Neither Kotlin edits nor a server are required for another song.

On the phone, open **Animated lyrics** and select a song. The demo plays silently and supports seeking. **Follow music player** switches to the current matched track. On the car screen, **Menu → Animated lyrics** enables automatic selection. Missing timing, ambiguous matches, missing assets or unsupported recordings fall back to standard lyrics. Use the car display only while parked. The display has no continuous parking check.

See [Titanium](TITANIUM.md) for the original recording and layout. For inspection, set FLOW_FRAMES to an existing directory before running the tests with --rerun. SongRenderTest samples each song and can filter to one FLOW_SONG ID. The export uses the same car surface callback on a simulated host. It does not measure real projection latency.
