"""Reduce decoded mono samples to 19 smooth frequency envelopes. Requires NumPy."""

import numpy as np

RATE = 16000
WINDOW = 2048
HOP = 640  # 40 ms
BANDS = 19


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
