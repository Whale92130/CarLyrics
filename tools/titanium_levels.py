"""Reduce the album mix to 19 smooth frequency envelopes. Requires NumPy and FFmpeg."""

import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 16000
WINDOW = 2048
HOP = 640  # 40 ms
BANDS = 19
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/titanium.levels"


def levels(samples):
    # Zero-phase analysis keeps drum transients aligned with media time.
    padded = np.pad(samples, WINDOW // 2)
    frames = np.lib.stride_tricks.sliding_window_view(padded, WINDOW)[::HOP]
    freq = np.fft.rfftfreq(WINDOW, 1 / RATE)
    edges = np.geomspace(38, 7700, BANDS + 1)
    bands = np.searchsorted(freq, edges)
    power = np.abs(np.fft.rfft(frames * np.hanning(WINDOW))) ** 2
    energy = np.stack([power[:, lo:hi].mean(axis=1) for lo, hi in zip(bands, bands[1:])], axis=1)
    # Normalize bands separately so kick, voice and cymbals all read clearly.
    db = 10 * np.log10(energy + 1e-10)
    peak = np.percentile(db, 99.6, axis=0)
    value = np.clip(1 + (db - peak) / 29, 0, 1) ** 1.65
    # Fast attack, soft release. Store the result so seeks are deterministic.
    for i in range(1, len(value)):
        value[i] = np.maximum(value[i], value[i - 1] * .75)
    return np.rint(value * 255).astype(np.uint8)


if __name__ == "__main__":
    pcm = subprocess.check_output([
        "ffmpeg", "-v", "error", "-i", sys.argv[1], "-vn", "-ac", "1",
        "-ar", str(RATE), "-f", "f32le", "pipe:1",
    ])
    samples = np.frombuffer(pcm, dtype="<f4")
    if abs(len(samples) / RATE - 245.134) > .05:
        raise SystemExit("Expected the 245.134-second album mix")
    OUTPUT.write_bytes(levels(samples).tobytes())
