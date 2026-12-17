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

## Choose colors from the release

Inspect the extracted cover.png in scratch. If absent, use supplied artwork or verify the exact release artwork when available. Use related visuals or a user-specified theme if the art is missing or too neutral. Tell the user when using an inferred theme. Never install cover images. Pick two legible signature hues, a bright neutral and close variations. Check contrast on the dark background. Keep color choices consistent for repeated hooks and reserve the strongest contrast for key words.

Set all six roles in the top-level palette of song.json. The names are cue roles, not fixed hues. WHITE is the normal lyric, ICE colors title credits and one side of the ring, SUN the contrasting side. FIRE, VIOLET and ROSE are emphasis variations. Use opaque #RRGGBB. For example, Cyberpunk uses electric yellow and blue. Choose a fresh palette for each release.

~~~json
{"palette":{"WHITE":"#E2F6FF","ICE":"#25CEFF","SUN":"#FCEE09","FIRE":"#FFE316","VIOLET":"#60ACFF","ROSE":"#FCEE09"}}
~~~

## Author and review the score

1. Inspect the recording, using the video-understanding skill for supported clips when available. For audio-only input, use a temporary MP4 with the original audio and a neutral visual if needed. Keep the original time base. Use a compatible word aligner when available, then listen around attacks, held notes, repeated choruses and transitions. A line timestamp alone is insufficient for word timing. Mark unresolved estimates honestly.
2. Fill lines in song.json with absolute integer milliseconds in playback order. This file is an authoring intermediate. Each line contains words, with optional pan [start_ms,end_ms]. Each word has text, start, end, optional color and marks. A mark is [letter_count,offset_ms_from_word_start]. Use increasing inner syllable boundaries. Choose WHITE, ICE, SUN, FIRE, VIOLET or ROSE. Keep the printed words and all lyric timestamps inside the recording. Example with original placeholder words only:

~~~json
{"words":[{"text":"Night","start":5200,"end":5600},{"text":"RISING","start":5640,"end":6760,"color":"ICE","marks":[[3,460]]}]}
~~~

3. Follow Titanium's restrained motion. Use clean vertical transitions, horizontal travel only where the line needs it, progressive letter fill and meaningful colors. Capitalize key words sparingly. Let the color settle smoothly when each word ends, without a pulse. Keep whole glyphs still. No emoji or letter jitter. Preserve the wide layout and title and artist cards. Show the pulsing circular waveform only in vocal gaps lasting at least 8 seconds, never behind lyrics. Keep lyrics visible without a waveform during shorter gaps. If no gap qualifies, omit the waveform entirely. Use exactly three one-second count-in steps ending on the next vocal after a qualifying gap. No countdown on the outro.
4. Keep title and artist cards still. Fit each credit once per viewport size and keep its scale, center, baseline and margins fixed through the fade. Animate opacity only. On a short intro, finish the fade before the first lyric enters and switch to the footer layout while the card is invisible. Never ease reserved footer space under a visible card. Leave the long-intro waveform and count-in timing intact.
5. Check the result with the bundled validator. Review every flagged gap, and separately check vocal accuracy by ear.

~~~sh
python3 .agents/skills/animate-lyrics/scripts/check_score.py /tmp/new-song/song.json
~~~

## Optional animation for strong beat drops

Use the Spark preview of *I Really Want to Stay at Your House* as the reference. Default to the ordinary lyric animation. Listen for a distinct buildup or moment of restraint followed by a sudden, sustained change in bass and rhythmic energy. Skip this effect for ordinary chorus changes, isolated drum hits, steady grooves and uncertain cases. Choose only the drops that benefit from the contrast. A song can have none.

- Mark each selected bass impact and release by ear in the exact recording. The vocal pickup may precede the hit. Use playback time for the entire effect so pausing and seeking reproduce the same frame.
- On impact, expand a solid circle from the center of the full app surface to its farthest corner in about 460 ms, starting fast and easing out. Use the song's dominant artwork color for the disc and its second signature color for a thin leading shockwave. Add a bright rim and a few short tapered rays. Fade those accents within 380 ms.
- Cover 100% of the drawable app area, including the space behind playback controls, title, artist, progress bar and all margins. Keep Android Auto system insets clear. Draw the player and lyrics through the same moving circle so their colors change exactly where the edge passes. Keep the controls in place and the user’s light-mode preference intact.
- On a bright drop, use black for the title, artist, saved icon, played progress and transport icons. Use a translucent dark track for remaining progress and transparent button interiors with dark outlines. Restore the usual colors on contraction.
- Change the lyric colors only inside the moving circle. Keep the normal type, position, scrolling, word timing and progressive fill. On a bright field use black and a deep shade of the secondary hue for emphasis. On a dark field use a light neutral and a contrasting tint. Check readability across the moving edge. Yellow and navy are specific to the reference song.
- Hold the solid field through the drop. Contract it to the center over roughly 640 ms, ending at the musical release. Restore the ordinary palette as the edge retreats. Leave out extra bursts, shaking, flying text and post-word pulses.
- The brief shockwave is separate from the audio waveform. Preserve the 8-second vocal-gap rule. Review the lead-in, impact, hold and return with audio, and verify that passages without selected drops remain unchanged.

For bright drops, use the built-in `spark` object in song.json. Set `fill` and `rim` to palette roles, `emphasis` to a dark hex color and `windows_ms` to ordered [impact, release] pairs. See ANIMATIONS.md. Omit this object for songs without selected drops.

## Add to the app

Use the catalog in app/src/main/assets/animations. For preview-only requests, use an isolated temporary checkout of the current revision including relevant local renderer and skill changes so no song is installed into the user's working tree.

1. Set title and artist to the exact credits to display. Add title_aliases and artist_aliases arrays when a player reports different versions of those credits. Keep live, remix, clean and album recordings separate. Use min_duration_ms and max_duration_ms if the default ±2 seconds is too broad. Confirm the song ID is unique.
2. Install with the command below. Use --replace instead of --install only for an explicitly requested update to the same song. Preserve previous work and never overwrite another track. The installer writes track.json, lines.json and the song's .levels file. The phone picker and car display discover them automatically.

~~~sh
python3 .agents/skills/animate-lyrics/scripts/check_score.py /tmp/new-song/song.json --install
~~~

3. Keep the audio and all exports outside Git. Preserve HUD behavior, control placement, tap targets and parking behavior. For a selected strong drop, use existing renderer support if available. If the effect needs custom drawing, scope it to the selected recording and its marked windows. Keep preview-only changes in the isolated checkout. Leave the renderer unchanged for ordinary songs. If the user requests a push, review the diff and include only the intended song's files on the requested branch.

## Verify and deliver

Run the Android tests and debug build. Set FLOW_FRAMES to an existing scratch directory for layout captures. Test a transition into the new song, seeking, pause, replay and return to another song. Verify normal lyrics remain the fallback when timing is missing or matching is ambiguous.

~~~sh
bash gradlew testDebugUnitTest assembleDebug
python3 .agents/skills/animate-lyrics/scripts/render.py artist-title-version "path/to/audio.mp3" /tmp/new-song/preview.mp4
~~~

Use 30 FPS by default. For a requested smoother preview append --fps 60. Append --height 1080 for 1920 × 1080 instead of the default 1024 × 576. Keep the phone and car preference independent of export settings. Render each frame from absolute media time. Reuse measured text, paths, cached scores and palettes. Keep asset reads, artwork sampling and repeated layout work out of frame drawing. Do not change easing, cue times, effect strength or waveform samples to reach a target frame rate. When editing the renderer, compare FLOW_FRAMES captures at equal timestamps before and after, with diagnostics off. Check both rates, seeks, pauses and reconnects. A 60 FPS file cannot establish the frame rate of a physical head unit.

The render helper chooses the installed ID, runs the Android car surface exporter, adds the supplied audio and checks both durations. Use a new MP4 path each time. Inspect frames of the new song at 800 × 360, 1440 × 540, 1280 × 480 and inset wide sizes. Check that credits fit and lyrics and short pauses have no waveform. Step through the last 600 ms before the first vocal on compact and wide hosts. Compare the title and artist bounds before and during the fade, excluding the moving progress bar. Check for sideways jumps, resizing or overlap with lyrics. During qualifying gaps verify the ring stays circular, fits inside the display and pulses with the bass in both palette colors. For each drop, inspect the moving edge across the footer, confirm all four corners fill, and check progress and player icons during the hold and after the return. Check paused and repeated frames at the same timestamp for identical geometry. Review the beginning, hooks, instrumental transitions and ending with the audio. Fix drift before delivery.

Return a playable preview, the song ID, changes and debug APK when built. Report uncertain timing, missing tests and whether the branch was pushed. Distinguish a simulation from a real head unit. Test only while parked.
