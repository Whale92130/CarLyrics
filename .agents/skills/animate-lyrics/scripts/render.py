"""Render one installed animation through the simulated Android car screen and mux its audio."""
import argparse
from fractions import Fraction
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile


def probe(path):
    raw = subprocess.check_output([
        "ffprobe", "-v", "error", "-show_entries", "stream=codec_type,duration",
        "-of", "json", str(path)
    ])
    return {s["codec_type"]: float(s["duration"]) for s in json.loads(raw)["streams"]
            if s.get("duration") not in (None, "N/A")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("id")
    parser.add_argument("audio", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--fps", type=int, choices=(30, 60), default=30)
    parser.add_argument("--height", type=int, choices=(576, 1080), default=576)
    parser.add_argument("--offline", action="store_true", help="Use cached Gradle dependencies")
    parser.add_argument("--init-script", type=Path, help="Optional local Gradle configuration")
    args = parser.parse_args()
    if not re.fullmatch("[a-z0-9]+(-[a-z0-9]+)*", args.id):
        parser.error("Invalid song id")
    meta = Path("app/src/main/assets/animations") / args.id / "track.json"
    if not meta.is_file():
        parser.error("Install the song and run from the CarLyrics checkout")
    expected = json.loads(meta.read_text(encoding="utf-8"))["duration_ms"] / 1000
    audio = args.audio.resolve(strict=True)
    output = args.output.resolve()
    if output.exists() or output.suffix.lower() != ".mp4" or Path.cwd() in output.parents:
        parser.error("Choose a new .mp4 file outside the repository")
    if abs(probe(audio).get("audio", -1) - expected) > .25:
        parser.error("Audio duration differs from the score. Check the recording and song id.")
    with tempfile.TemporaryDirectory() as tmp:
        silent = Path(tmp) / "silent.mp4"
        wrapper = [str(Path("gradlew.bat").resolve())] if os.name == "nt" else ["bash", "gradlew"]
        cmd = wrapper + [":app:testDebugUnitTest", "--tests",
               "*SongRenderTest.renderOnCarHost", "--rerun", "--max-workers=3"]
        if args.offline:
            cmd.append("--offline")
        if args.init_script:
            cmd.extend(["--init-script", str(args.init_script)])
        subprocess.run(cmd, env=dict(os.environ, FLOW_VIDEO=str(silent), FLOW_SONG=args.id,
                                     FLOW_FPS=str(args.fps), FLOW_HEIGHT=str(args.height)), check=True)
        if abs(probe(silent).get("video", -1) - expected) > .05:
            parser.error("Renderer produced an unexpected video duration")
        subprocess.run(["ffmpeg", "-loglevel", "error", "-nostdin", "-n", "-i", str(silent),
                        "-i", str(audio), "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy",
                        "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", str(output)], check=True)
        durations = probe(output)
        if any(abs(durations.get(k, -1) - expected) > .25 for k in ("audio", "video")):
            parser.error("Export duration check failed")
        stream = json.loads(subprocess.check_output([
            "ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
            "stream=avg_frame_rate,width,height", "-of", "json", str(output)
        ]))["streams"][0]
        if (Fraction(stream["avg_frame_rate"]) != args.fps or stream["height"] != args.height
                or stream["width"] != args.height * 16 // 9):
            parser.error("Export frame rate or resolution check failed")
        print(output, durations, stream)


if __name__ == "__main__":
    main()
