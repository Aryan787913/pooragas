"""
PooraGas - quick look at liquid vs gas vs air probes.

Pull the data off the phone first:
    adb pull /sdcard/Android/data/com.pooragas.datacollector/files ./data

Then:
    pip install numpy scipy matplotlib
    python analyze.py ./data            # sweep mode (default)
    python analyze.py ./data tap        # tap mode

It reads probes.csv + the .wav files and makes three plots for the chosen mode:
  1) average spectrum per label  (do liquid / gas / air separate?)
  2) ring-out from the loudest point  (liquid should die fastest)
  3) ring-out on a log scale, so the decay slope is a straight line

The "air" label is the baseline: the phone's speaker reaching its own mic with
nothing useful behind it. Liquid and gas should both differ from air, and from
each other. If liquid and gas sit on top of each other, switch to tap mode.
"""

import csv
import sys
import os
import wave
import numpy as np
import matplotlib.pyplot as plt

SAMPLE_RATE = 48000
COLOURS = {"liquid": "tab:blue", "gas": "tab:orange", "air": "tab:green"}


def read_wav(path):
    with wave.open(path, "rb") as w:
        n = w.getnframes()
        raw = w.readframes(n)
    return np.frombuffer(raw, dtype=np.int16).astype(np.float64)


def spectrum(sig):
    sig = sig - np.mean(sig)
    if len(sig) < 8:
        return np.array([0.0])
    win = np.hanning(len(sig))
    mag = np.abs(np.fft.rfft(sig * win))
    mag = mag / (np.max(mag) + 1e-9)
    return 20 * np.log10(mag + 1e-6)


def ringout_from_peak(sig, ms_after=600):
    """Envelope starting at the loudest sample. Works for sweep and tap."""
    env = np.abs(sig)
    # smooth 5 ms
    k = max(1, int(SAMPLE_RATE * 0.005))
    env = np.convolve(env, np.ones(k) / k, mode="same")
    peak = int(np.argmax(env))
    end = min(len(env), peak + int(SAMPLE_RATE * ms_after / 1000))
    tail = env[peak:end]
    if len(tail) < 2:
        return np.array([1.0, 1.0])
    return tail / (tail[0] + 1e-9)


def load(folder, mode):
    csv_path = os.path.join(folder, "probes.csv")
    if not os.path.exists(csv_path):
        print("No probes.csv in", folder)
        return None
    groups = {"liquid": [], "gas": [], "air": []}
    with open(csv_path) as f:
        for r in csv.DictReader(f):
            row_mode = r.get("mode", "sweep").strip()
            label = r.get("label", "").strip()
            if row_mode == mode and label in groups:
                wav = os.path.join(folder, r["filename"].strip())
                if os.path.exists(wav):
                    groups[label].append(wav)
    return groups


def main(folder, mode):
    groups = load(folder, mode)
    if groups is None:
        return
    for k, v in groups.items():
        print(f"{mode} / {k}: {len(v)} probes")
    present = {k: v for k, v in groups.items() if v}
    if len(present) < 2:
        print("Need at least two labels with data in this mode. Record more.")
        return

    fig, (ax1, ax2, ax3) = plt.subplots(1, 3, figsize=(17, 5))

    # 1) average spectrum
    for label, files in present.items():
        specs = [spectrum(read_wav(p)) for p in files]
        L = min(len(s) for s in specs)
        specs = np.array([s[:L] for s in specs])
        mean = specs.mean(axis=0)
        freqs = np.fft.rfftfreq(2 * (L - 1), 1 / SAMPLE_RATE)[:L]
        ax1.plot(freqs, mean, color=COLOURS[label], label=f"{label} (n={len(files)})")
    ax1.set_xlim(100, 9000)
    ax1.set_xlabel("Frequency (Hz)")
    ax1.set_ylabel("Level (dB)")
    ax1.set_title("Average spectrum")
    ax1.legend()
    ax1.grid(alpha=0.3)

    # 2) ring-out from the peak (linear)
    # 3) same on a log scale
    for label, files in present.items():
        curves = [ringout_from_peak(read_wav(p)) for p in files]
        L = min(len(c) for c in curves)
        curves = np.array([c[:L] for c in curves])
        mean = curves.mean(axis=0)
        t = np.arange(L) / SAMPLE_RATE * 1000
        ax2.plot(t, mean, color=COLOURS[label], label=label)
        ax3.plot(t, 20 * np.log10(mean + 1e-4), color=COLOURS[label], label=label)
    ax2.set_xlabel("Time after peak (ms)")
    ax2.set_ylabel("Envelope (normalised)")
    ax2.set_title("Ring-out (linear)")
    ax2.legend()
    ax2.grid(alpha=0.3)
    ax3.set_xlabel("Time after peak (ms)")
    ax3.set_ylabel("Envelope (dB)")
    ax3.set_title("Ring-out (log) - straighter = cleaner decay")
    ax3.legend()
    ax3.grid(alpha=0.3)

    plt.tight_layout()
    out = os.path.join(folder, f"liquid_vs_gas_{mode}.png")
    plt.savefig(out, dpi=120)
    print("Saved", out)
    plt.show()


if __name__ == "__main__":
    folder = sys.argv[1] if len(sys.argv) > 1 else "./data"
    mode = sys.argv[2] if len(sys.argv) > 2 else "sweep"
    main(folder, mode)
