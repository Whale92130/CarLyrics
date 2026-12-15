"""Check CarLyrics authoring data. This cannot assess whether the singer is in sync."""
import argparse
import json
from pathlib import Path
import re
import shutil
import tempfile

MIN_GAP_MS = 8_000


def require(ok, message):
    if not ok:
        raise ValueError(message)


def check(path):
    score = json.loads(path.read_text(encoding="utf-8"))
    require(isinstance(score, dict), "Expected a song object")
    for key in ("id", "title", "artist"):
        require(isinstance(score.get(key), str) and score[key].strip(), f"Missing {key}")
    require(re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", score["id"]), "Invalid song id")
    require(score["levels"] == score["id"] + ".levels", "Levels filename must match song id")
    for key in ("title_aliases", "artist_aliases"):
        values = score.get(key, [])
        require(isinstance(values, list) and all(isinstance(v, str) and v.strip() for v in values),
                f"Invalid {key}")
    roles = {"WHITE", "ICE", "SUN", "FIRE", "VIOLET", "ROSE"}
    palette = score.get("palette", {})
    require(isinstance(palette, dict) and palette.keys() <= roles, "Unknown palette role")
    for key, color in palette.items():
        require(isinstance(color, str) and re.fullmatch(r"#[0-9a-fA-F]{6}", color),
                f"Expected #RRGGBB for {key}")
    length = score["duration_ms"]
    require(type(length) is int and 0 < length <= 2147483647, "Invalid duration")
    low = score.get("min_duration_ms", max(1, length - 2000))
    high = score.get("max_duration_ms", length + 2000)
    require(type(low) is int and type(high) is int and 0 < low <= length <= high,
            "Duration outside match bounds")
    if "trimmed_duration_ms" in score:
        trimmed = score["trimmed_duration_ms"]
        require(type(trimmed) is int and low <= trimmed < length, "Invalid trimmed duration")
    if "spark" in score:
        spark = score["spark"]
        require(isinstance(spark, dict) and spark.get("fill") in roles and spark.get("rim") in roles,
                "Spark fill and rim must name palette roles")
        require(re.fullmatch(r"#[0-9a-fA-F]{6}", spark.get("emphasis", "")), "Invalid Spark text color")
        windows = spark.get("windows_ms")
        require(isinstance(windows, list) and windows, "Spark requires drop timings")
        previous = 0
        for window in windows:
            require(isinstance(window, list) and len(window) == 2 and all(type(t) is int for t in window)
                    and previous <= window[0] <= window[1] - 1100 and window[1] <= length,
                    "Spark windows must be ordered, non-overlapping and allow 460 ms in and 640 ms out")
            previous = window[1]
    require(score["frame_ms"] == 40 and score["bands"] == 19, "Expected 19 bands every 40 ms")
    frames, remainder = divmod(length, 40)
    size = path.with_name(score["levels"]).stat().st_size
    # Duration rounded to a millisecond can fall on the next 40 ms boundary.
    require(size == (frames + 1) * 19 or (remainder == 0 and size == frames * 19),
            "Level file length disagrees with the recording")
    require(isinstance(score.get("lines"), list) and score["lines"], "No lyric lines")
    previous = count = 0
    gaps = []
    for i, line in enumerate(score["lines"], 1):
        words = line["words"]
        require(isinstance(words, list) and words, f"Line {i} has no words")
        for j, word in enumerate(words, 1):
            label = f"Line {i}, word {j}"
            text, start, end = word["text"], word["start"], word["end"]
            require(isinstance(text, str) and text.strip(), label + " needs text")
            require(type(start) is int and type(end) is int and previous <= start < end <= length,
                    label + " overlaps another cue or has invalid bounds")
            require(word.get("color", "WHITE") in roles,
                    label + " has an unknown color")
            if start - previous >= MIN_GAP_MS:
                require(j == 1, label + " needs a new line after the break")
                gaps.append((previous, start, start - 3000))
            last_letter = last_time = 0
            require(isinstance(word.get("marks", []), list), label + " marks must be an array")
            for letter, offset in word.get("marks", []):
                require(type(letter) is int and type(offset) is int and
                        last_letter < letter < len(text) and last_time < offset < end - start,
                        label + " has invalid syllable marks")
                last_letter, last_time = letter, offset
            count += 1
            previous = end
        if "pan" in line:
            a, b = line["pan"]
            require(type(a) is int and type(b) is int and words[0]["start"] <= a < b <= previous,
                    f"Line {i} has invalid pan bounds")
    if length - previous >= MIN_GAP_MS:
        gaps.append((previous, length, None))
    return {"lines": len(score["lines"]), "words": count,
            "gaps_ms_start_end_countdown": gaps}


def install(path, replace):
    """Only copy metadata, vocal cues and the spectrum into Android assets."""
    root = Path("app/src/main/assets")
    require(root.is_dir(), "Run from the CarLyrics checkout")
    song = json.loads(path.read_text(encoding="utf-8"))
    dest = root / "animations" / song["id"]
    require(not dest.exists() or replace, f"{dest} already exists. Use --replace to update it")
    keys = ("id", "title", "artist", "title_aliases", "artist_aliases", "duration_ms",
            "min_duration_ms", "max_duration_ms", "trimmed_duration_ms", "palette",
            "spark", "levels", "bands", "frame_ms")
    metadata = {k: song[k] for k in keys if k in song}
    cues = [json.dumps(line, ensure_ascii=False) for line in song["lines"]]
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
        folder = Path(tmp)
        (folder / "track.json").write_text(json.dumps(metadata, indent=2, ensure_ascii=False) + "\n",
                                             encoding="utf-8")
        (folder / "lines.json").write_text("[\n  " + ",\n  ".join(cues) + "\n]\n", encoding="utf-8")
        shutil.copyfile(path.with_name(song["levels"]), folder / song["levels"])
        dest.mkdir(exist_ok=replace)
        for file in folder.iterdir():
            file.replace(dest / file.name)
    print(f"Installed {dest}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("score", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--install", action="store_true", help="Add a new validated song to the app")
    mode.add_argument("--replace", action="store_true", help="Install and allow replacing this song ID")
    args = parser.parse_args()
    try:
        print(json.dumps(check(args.score)))
        if args.install or args.replace:
            install(args.score, args.replace)
    except (ValueError, TypeError, KeyError, OSError) as exc:
        parser.error(str(exc))
