"""Prepare one recording in a new scratch folder using CarLyrics' spectral analyzer."""
import argparse
import json
from pathlib import Path
import re
import runpy
import subprocess

import numpy as np


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path)
    parser.add_argument("--id", required=True, help="lowercase artist-title-version")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", args.id):
        parser.error("Use lowercase letters, numbers and single hyphens for --id")
    source = args.audio.resolve(strict=True)
    folder = args.output.resolve()
    root = Path.cwd().resolve()
    analyzer = Path(__file__).with_name("spectrum.py")
    if not (root / "app/src/main/assets").is_dir():
        parser.error("Run from the CarLyrics checkout")
    if folder == root or root in folder.parents or folder.exists():
        parser.error("Choose a new output directory outside the repository")
    module = runpy.run_path(str(analyzer))
    rate, hop, bands = (module[key] for key in ("RATE", "HOP", "BANDS"))
    probe = json.loads(subprocess.check_output([
        "ffprobe", "-v", "error", "-show_entries", "format_tags=title,artist,album:stream=index:stream_disposition=attached_pic",
        "-of", "json", str(source)
    ]))
    tags = probe.get("format", {}).get("tags", {})
    tags = {k.lower(): v for k, v in tags.items()}
    pcm = subprocess.check_output([
        "ffmpeg", "-nostdin", "-v", "error", "-i", str(source), "-map", "0:a:0",
        "-vn", "-ac", "1", "-ar", str(rate), "-f", "f32le", "pipe:1",
    ])
    samples = np.frombuffer(pcm, dtype="<f4")
    if not samples.size:
        parser.error("No audio samples decoded")
    data = module["levels"](samples)
    if data.shape != (1 + len(samples) // hop, bands) or data.dtype != np.uint8:
        parser.error("Unexpected spectrum format. Check the current app's levels reader.")
    score = dict(id=args.id, title=tags.get("title", ""), artist=tags.get("artist", ""),
                 album=tags.get("album", ""), duration_ms=round(len(samples) * 1000 / rate),
                 levels=args.id + ".levels", bands=bands, frame_ms=hop * 1000 // rate, lines=[])
    folder.mkdir(parents=True, exist_ok=False)
    # Keep artwork in scratch only. The renderer needs just the chosen colors.
    for stream in probe.get("streams", []):
        if stream.get("disposition", {}).get("attached_pic"):
            cover = folder / "cover.png"
            result = subprocess.run([
                "ffmpeg", "-nostdin", "-v", "error", "-i", str(source), "-map",
                f"0:{stream['index']}", "-frames:v", "1", "-vf", "scale=512:-1", str(cover)
            ])
            if result.returncode == 0 and cover.is_file():
                print(f"Review {cover} and set the song palette.")
                break
    score["palette"] = {}
    (folder / score["levels"]).write_bytes(data.tobytes())
    (folder / "song.json").write_text(json.dumps(score, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Prepared {score['duration_ms']} ms and {data.size} bytes in {folder}")
    print("Review the metadata and author the word timings before checking the score.")


if __name__ == "__main__":
    main()
