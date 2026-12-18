"""Render the MoonTable night loop with NumPy and FFmpeg; no samples needed."""
from pathlib import Path
import subprocess

import numpy as np


rate = 24000
loop = np.zeros(64 * rate)


def tone(start, length, pitch, volume, bell=False):
    t = np.arange(int(length * rate)) / rate
    phase = 2 * np.pi * 440 * 2 ** ((pitch - 69) / 12) * t
    if bell:
        envelope = (1 - np.exp(-18 * t)) * np.exp(-0.84 * t) * (1 - t / length)
        wave = np.sin(phase) + 0.27 * np.sin(phase * 2.012) + 0.08 * np.sin(phase * 4.17)
    else:
        envelope = np.sin(np.pi * t / length) ** 2
        wave = np.sin(phase) + 0.55 * np.sin(phase * 1.006) + 0.22 * np.sin(phase * 2)
    # Wrap sustained notes into the opening bars.
    loop[(round(start * rate) + np.arange(len(t))) % len(loop)] += volume * envelope * wave


for bar, root in enumerate((38, 34, 41, 36, 38, 34, 31, 33)):
    start = 8 * bar
    tone(start - 4, 16, root, 1)
    tone(start - 2, 13, root + 7, 0.48)
    tone(start, 12, 57 if bar % 4 < 2 else 55, 0.23)

for start, note in [(2, 69), (5, 76), (11, 74), (17, 65), (21, 72), (27, 67),
                    (34, 69), (37, 77), (42, 76), (45, 74), (51, 70), (58, 69), (60, 64)]:
    for echo in range(4):
        tone(start + echo * 0.75, 6, note, 0.65 * 0.38 ** echo, bell=True)

out = Path(__file__).resolve().parents[1] / "app/src/main/assets/music/night.ogg"
out.parent.mkdir(exist_ok=True)
pcm = (loop * (0.09 / np.std(loop))).astype("<f4")
subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(rate),
                "-ac", "1", "-i", "pipe:0", "-c:a", "libvorbis", "-q:a", "4", str(out)],
               input=pcm.tobytes(), check=True)
