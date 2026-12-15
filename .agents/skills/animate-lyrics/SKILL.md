---
name: animate-lyrics
description: Create or retime a full-song CarLyrics animation from the user's recording. Use when asked to animate a new song in the Titanium style, render a synced preview, or integrate a timed song into the CarLyrics Android app.
---

# Animate a song for CarLyrics

Start in the CarLyrics project. Read the current branch, working tree, project instructions, ANIMATIONS.md and the actual renderer before editing. Preserve ongoing work. Use the experiment branch or a feature branch based on it. Leave main alone. Respect preview-only requests. Push only when requested, with no recordings, exports, signing keys or local settings in the commit.

## Get the right recording

- Use the exact full recording supplied by the user, including the lead-in. Resolve an accessible Drive link if needed. A song name or streaming link can identify the release but cannot establish accurate timings by itself.
- Use tags when unambiguous. Confirm title, artist and mix only if missing or conflicting. Prefer the user's timed lyrics (enhanced LRC, TTML or equivalent). Otherwise use supplied lyrics or an available matching transcript, and check the words and repetitions against the recording. Request missing material if necessary.
- Use Python 3 with NumPy, FFmpeg and ffprobe. Run from the checkout root with a fresh scratch directory outside the repo. Substitute real paths and a unique lowercase song ID.

~~~sh
python3 .agents/skills/animate-lyrics/scripts/prepare.py "path/to/audio.mp3" --id artist-title-version --output /tmp/new-song
~~~

Read the resulting song.json. Fill in missing metadata and correct the version. The .levels file describes the equalizer only. It cannot tell when words are sung. The helper reads the first audio stream, generates a separate spectrum and never modifies the app.

## Author and review the score

1. Inspect the recording, using the video-understanding skill for supported clips when available. For audio-only input, use a temporary MP4 with the original audio and a neutral visual if needed. Keep the original time base. Use a compatible word aligner when available, then listen around attacks, held notes, repeated choruses and transitions. A line timestamp alone is insufficient for word timing. Mark unresolved estimates honestly.
2. Fill lines in song.json with absolute integer milliseconds in playback order. This file is an authoring intermediate. Each line contains words, with optional pan [start_ms,end_ms]. Each word has text, start, end, optional color, glow and marks. A mark is [letter_count,offset_ms_from_word_start]. Use increasing inner syllable boundaries. Choose WHITE, ICE, SUN, FIRE, VIOLET or ROSE. Keep the printed words and all lyric timestamps inside the recording. Example with original placeholder words only:

~~~json
{"words":[{"text":"Night","start":5200,"end":5600},{"text":"RISING","start":5640,"end":6760,"color":"ICE","glow":true,"marks":[[3,460]]}]}
~~~

3. Follow Titanium's restrained motion. Use clean vertical transitions, horizontal travel only where the line needs it, progressive letter fill and meaningful colors. Capitalize key words sparingly. Glow only after an emphasized word. Keep whole glyphs still. No emoji or letter jitter. Preserve the wide layout, title and artist cards, the 15-second minimum vocal gap for the spectrum, and exactly three one-second count-in steps ending on the next vocal. Keep lyrics visible for shorter gaps. No countdown on the outro.
4. Check the result with the bundled validator. Review every flagged gap, and separately check vocal accuracy by ear.

~~~sh
python3 .agents/skills/animate-lyrics/scripts/check_score.py /tmp/new-song/song.json
~~~

## Add to the app

Use the catalog in app/src/main/assets/animations. For preview-only requests, use an isolated temporary checkout of the current revision so no song is installed into the user's working tree.

1. Set title and artist to the exact credits to display. Add title_aliases and artist_aliases arrays when a player reports different versions of those credits. Keep live, remix, clean and album recordings separate. Use min_duration_ms and max_duration_ms if the default ±2 seconds is too broad. Confirm the song ID is unique.
2. Install with the command below. Use --replace instead of --install only for an explicitly requested update to the same song. Preserve previous work and never overwrite another track. The installer writes track.json, lines.json and the song's .levels file. The phone picker and car display discover them automatically.

~~~sh
python3 .agents/skills/animate-lyrics/scripts/check_score.py /tmp/new-song/song.json --install
~~~

3. Keep the audio and all exports outside Git. Do not change the renderer, HUD, controls or parking behavior to add a song. If the user requests a push, review the diff and include only the intended song's files on the requested branch.

## Verify and deliver

Run the Android tests and debug build. Set FLOW_FRAMES to an existing scratch directory for layout captures. Test a transition into the new song, seeking, pause, replay and return to another song. Verify normal lyrics remain the fallback when timing is missing or matching is ambiguous.

~~~sh
bash gradlew testDebugUnitTest assembleDebug
python3 .agents/skills/animate-lyrics/scripts/render.py artist-title-version "path/to/audio.mp3" /tmp/new-song/preview.mp4
~~~

The render helper chooses the installed ID, runs the Android car surface exporter, adds the supplied audio and checks both durations. Use a new MP4 path each time. Inspect frames of the new song at 800 × 360, 1440 × 540, 1280 × 480 and inset wide sizes. Check that credits and bars use the full available width and that sung words stay visible. Review the beginning, hooks, instrumental transitions and ending with the audio. Fix drift before delivery.

Return a playable preview, the song ID, changes and debug APK when built. Report uncertain timing, missing tests and whether the branch was pushed. Distinguish a simulation from a real head unit. Test only while parked.
