"""
PooraGas - replay of the app's brain on real taps (fallback demo + check).

Mirrors the Android code exactly:
  - tap tracking and rejection  (GasActivity.kt: trackedPitch, collectTaps, keepAgreeing)
  - pitch ratio -> kg curve     (GasBrain.kt: Curve)
  - Kalman blend of sound+usage (GasBrain.kt: GasFilter)
  - refill alert rule           (GasActivity.kt: planRefillAlert)

Usage
  python replay_gasbrain.py taps.csv                  # default demo plan (see below)
  python replay_gasbrain.py taps.csv --plan plan.csv  # your own timeline
  python replay_gasbrain.py --simulate                # SIMULATION of 4 cylinders (no real data)

plan.csv columns:  day,action,container,kg
  action = new | check | finished | weigh
  container = which taps in taps.csv to use (new/check/finished)
  kg = scale reading minus TW (weigh only)

Default demo plan (only real data we have, 17 Dec 2026):
  day 0  : new   with container "cylinder1" (full 14.2 kg cylinder)
  day 26 : check with container "cylinder2" (a DIFFERENT, nearly empty cylinder, ~1 kg by estimate)
  This is a demonstration of the logic on real taps, not an accuracy test.

Needs only Python 3 (no extra packages).
"""
import argparse
import csv
import math
import random
import statistics
import sys

# ---------------- Constants (same as the app) ----------------
FULL_KG = 14.2
REF_FULL_HZ = 632.75
SHORT_FILL_RATIO = 1.03
AGREE_PCT = 1.5
MIN_DECAY_MS = 15.0
BAND = (500.0, 1200.0)
ALERT_DAYS = 3.0
CURVE_FILL = [0.0, 0.25, 0.5, 0.75, 1.0]
DEFAULT_SHIFT = [1.0, 0.91, 0.765, 0.3825, 0.0]
DEFAULT_EMPTY_RATIO = 1.25


def clamp(x, lo, hi):
    return max(lo, min(hi, x))


# ---------------- Curve (GasBrain.kt) ----------------
class Curve:
    def __init__(self, shift=None, empty_ratio=DEFAULT_EMPTY_RATIO, learned=0):
        self.shift = list(shift) if shift is not None else list(DEFAULT_SHIFT)
        self.empty_ratio = empty_ratio
        self.learned = learned

    def shift_from_fill(self, fill):
        f = clamp(fill, 0.0, 1.0)
        for i in range(len(CURVE_FILL) - 1):
            if f <= CURVE_FILL[i + 1]:
                t = (f - CURVE_FILL[i]) / (CURVE_FILL[i + 1] - CURVE_FILL[i])
                return self.shift[i] + t * (self.shift[i + 1] - self.shift[i])
        return self.shift[-1]

    def fill_from_shift(self, s):
        x = clamp(s, 0.0, 1.0)
        for i in range(len(CURVE_FILL) - 1):
            s0, s1 = self.shift[i], self.shift[i + 1]
            if s1 <= x <= s0:
                t = 0.0 if s0 - s1 < 1e-9 else (s0 - x) / (s0 - s1)
                return CURVE_FILL[i] + t * (CURVE_FILL[i + 1] - CURVE_FILL[i])
        return 0.0 if x > self.shift[0] else 1.0

    def kg_from_ratio(self, ratio, er=None):
        er = self.empty_ratio if er is None else er
        s = clamp((ratio - 1.0) / (er - 1.0), 0.0, 1.0)
        return self.fill_from_shift(s) * FULL_KG

    def ratio_from_kg(self, kg):
        return 1.0 + self.shift_from_fill(kg / FULL_KG) * (self.empty_ratio - 1.0)

    def sound_sigma_kg(self, ratio):
        sigma_ratio, dr, de = 0.003, 0.002, 0.01
        slope = abs(self.kg_from_ratio(ratio + dr) - self.kg_from_ratio(ratio - dr)) / (2 * dr)
        sigma_e = 0.02 / math.sqrt(1.0 + self.learned)
        dkg_de = abs(self.kg_from_ratio(ratio, self.empty_ratio + de)
                     - self.kg_from_ratio(ratio, self.empty_ratio - de)) / (2 * de)
        model = 1.0 / math.sqrt(1.0 + self.learned)
        v = (sigma_ratio * slope) ** 2 + (sigma_e * dkg_de) ** 2 + model ** 2
        return clamp(math.sqrt(v), 0.2, 7.0)

    @staticmethod
    def _monotone(s):
        s = list(s)
        s[0], s[-1] = 1.0, 0.0
        for i in range(1, len(s) - 1):
            s[i] = clamp(s[i], 0.02, 0.99)
        for i in range(1, len(s) - 1):
            s[i] = min(s[i], s[i - 1] - 0.01)
        for i in range(len(s) - 2, 0, -1):
            s[i] = max(s[i], s[i + 1] + 0.01)
        return s

    def learn_point(self, fill, ratio):
        if fill < 0.06:
            if not (1.10 <= ratio <= 1.45):
                return self
            e = (self.empty_ratio * (self.learned + 1) + ratio) / (self.learned + 2)
            return Curve(self.shift, e, self.learned + 1)
        if fill > 0.97:
            return self
        s = clamp((ratio - 1.0) / (self.empty_ratio - 1.0), 0.0, 1.0)
        k = 1
        for i in range(1, 4):
            if abs(CURVE_FILL[i] - fill) < abs(CURVE_FILL[k] - fill):
                k = i
        ns = list(self.shift)
        w = 1.0 / (self.learned + 2)
        ns[k] += w * (s - self.shift_from_fill(fill))
        return Curve(self._monotone(ns), self.empty_ratio, self.learned + 1)

    def learn_cylinder(self, points, end_days, end_ratio, start_kg):
        w = 1.0 / (self.learned + 1.5)
        e = self.empty_ratio + w * (end_ratio - self.empty_ratio) if 1.10 <= end_ratio <= 1.45 else self.empty_ratio
        if end_days < 5.0 or len(points) < 4:
            return Curve(self.shift, e, self.learned + 1)
        sums, cnts = [0.0] * 5, [0] * 5
        for d, r in points:
            kg = start_kg * clamp(1.0 - d / end_days, 0.0, 1.0)
            fill = kg / FULL_KG
            s = clamp((r - 1.0) / (e - 1.0), 0.0, 1.0)
            for k in range(1, 4):
                if abs(fill - CURVE_FILL[k]) <= 0.125:
                    sums[k] += s
                    cnts[k] += 1
        ns = list(self.shift)
        for k in range(1, 4):
            if cnts[k] >= 2:
                ns[k] += w * (sums[k] / cnts[k] - ns[k])
        return Curve(self._monotone(ns), e, self.learned + 1)


# ---------------- Kalman filter (GasBrain.kt) ----------------
class GasFilter:
    def __init__(self, kg, rate, p00, p01, p11, t_days):
        self.kg, self.rate, self.p00, self.p01, self.p11, self.t = kg, rate, p00, p01, p11, t_days

    @staticmethod
    def start(start_kg, prior_rate, t_days):
        return GasFilter(start_kg, prior_rate, 0.15 ** 2, 0.0, (prior_rate * 0.5) ** 2, t_days)

    @property
    def sigma(self):
        return math.sqrt(max(self.p00, 0.0))

    def days_left(self):
        return self.kg / max(self.rate, 0.05)

    def predict(self, t_days):
        dt = t_days - self.t
        if dt <= 0:
            return
        q_kg, q_rate = 0.04, 0.0004
        self.kg = max(0.0, self.kg - self.rate * dt)
        n00 = self.p00 - 2 * dt * self.p01 + dt * dt * self.p11 + q_kg * dt
        n01 = self.p01 - dt * self.p11
        n11 = self.p11 + q_rate * dt
        self.p00, self.p01, self.p11, self.t = n00, n01, n11, t_days

    def update(self, z, sigma):
        s = self.p00 + sigma * sigma
        k0, k1 = self.p00 / s, self.p01 / s
        y = z - self.kg
        self.kg = clamp(self.kg + k0 * y, 0.0, FULL_KG + 0.5)
        self.rate = clamp(self.rate + k1 * y, 0.05, 3.0)
        n00 = (1 - k0) * self.p00
        n01 = (1 - k0) * self.p01
        n11 = self.p11 - k1 * self.p01
        self.p00, self.p01, self.p11 = max(n00, 1e-4), n01, max(n11, 1e-6)


# ---------------- Taps (GasActivity.kt) ----------------
def tracked_pitch(row):
    peaks = [row["peak1_hz"], row["peak2_hz"], row["peak3_hz"]]
    in_band = [p for p in peaks if BAND[0] <= p <= BAND[1]]
    return min(in_band) if in_band else row["peak1_hz"]


def pitch_from_taps(rows):
    """Returns (median pitch, kept, rejected_bad, dropped_disagree) like the app."""
    good, bad = [], 0
    for r in rows:
        p = tracked_pitch(r)
        if p < BAND[0] or p > BAND[1] or r["decay_ms"] < MIN_DECAY_MS:
            bad += 1
        else:
            good.append(p)
    if not good:
        return None, [], bad, 0
    m = statistics.median(good)
    kept = [p for p in good if abs(p - m) / m * 100.0 <= AGREE_PCT]
    if len(kept) < 3:
        return None, kept, bad, len(good) - len(kept)
    return statistics.median(kept), kept, bad, len(good) - len(kept)


def load_taps(path):
    out = {}
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            row = {k: r[k] for k in r}
            for k in ("peak1_hz", "peak2_hz", "peak3_hz", "decay_ms"):
                row[k] = float(r[k])
            out.setdefault(r["container"], []).append(row)
    return out


# ---------------- Replay ----------------
def replay(taps, plan, usual_days=30.0):
    curve = Curve()
    prior_rate = FULL_KG / usual_days
    state = {"full": None, "start_kg": FULL_KG, "filter": None, "start_day": None, "points": []}
    print(f"{'day':>5} {'action':<9} {'taps':>9} {'pitch Hz':>9} {'ratio':>7} "
          f"{'sound kg':>9} {'usage kg':>9} {'blended':>14} {'days left':>10}  note")

    for ev in plan:
        day, action = float(ev["day"]), ev["action"].strip()
        note = ""
        if action in ("new", "check", "finished"):
            rows = taps.get(ev["container"], [])
            pitch, kept, bad, dropped = pitch_from_taps(rows)
            tapinfo = f"{len(kept)}/{len(rows)}"
            if pitch is None:
                print(f"{day:5.1f} {action:<9} {tapinfo:>9}  -> not enough agreeing taps (bad {bad}, disagreeing {dropped})")
                continue
            if dropped:
                note += f"{dropped} tap(s) disagreed and were dropped; "
            if bad:
                note += f"{bad} tap(s) rejected; "

        if action == "new":
            ratio_norm = pitch / REF_FULL_HZ
            state.update(full=pitch, start_kg=FULL_KG, start_day=day, points=[(day, 1.0)])
            state["filter"] = GasFilter.start(FULL_KG, prior_rate, day)
            if ratio_norm > SHORT_FILL_RATIO:
                note += f"rings {100*(ratio_norm-1):.1f}% higher than typical full: weigh it"
            print(f"{day:5.1f} {action:<9} {tapinfo:>9} {pitch:9.2f} {1.0:7.3f} {FULL_KG:9.1f} {'':>9} "
                  f"{FULL_KG:8.1f} +-{0.15:4.2f} {FULL_KG/prior_rate:10.1f}  {note}")

        elif action == "check":
            full = state["full"] or REF_FULL_HZ
            ratio = pitch / full * curve.ratio_from_kg(state["start_kg"])
            sound_kg, sound_sig = curve.kg_from_ratio(ratio), curve.sound_sigma_kg(ratio)
            f = state["filter"]
            if f is None:
                f = GasFilter.start(sound_kg, prior_rate, day)
                f.p00 = sound_sig ** 2
                state["filter"] = f
                note += "no 'new cylinder' saved: using typical full pitch; "
            f.predict(day)
            usage_kg = f.kg
            gate = 3.0 * math.sqrt(max(f.p00, 0.0) + sound_sig ** 2)
            if abs(sound_kg - usage_kg) > gate:   # same 3-sigma mismatch rule as the app
                f.kg, f.p00, f.p01 = sound_kg, sound_sig ** 2, 0.0
                note += "sound/usage mismatch: sound trusted; "
            else:
                f.update(sound_kg, sound_sig)
            state["points"].append((day, ratio))
            pess = max(0.0, (f.kg - f.sigma) / max(f.rate, 0.05))
            if pess <= ALERT_DAYS:
                note += f"REFILL ALERT (pessimistic {pess:.1f} days)"
            print(f"{day:5.1f} {action:<9} {tapinfo:>9} {pitch:9.2f} {ratio:7.3f} {sound_kg:9.1f} {usage_kg:9.1f} "
                  f"{f.kg:8.1f} +-{f.sigma:4.2f} {f.days_left():10.1f}  {note}")

        elif action == "finished":
            if state["full"] is None:
                print(f"{day:5.1f} finished  -> no full sound saved, cannot learn")
                continue
            ratio = pitch / state["full"] * curve.ratio_from_kg(state["start_kg"])
            pts = [(d - state["start_day"], r) for d, r in state["points"]]
            lasted = day - state["start_day"]
            curve = curve.learn_cylinder(pts, lasted, ratio, state["start_kg"])
            if 5.0 <= lasted <= 120.0:
                r = state["start_kg"] / lasted
                prior_rate = r if prior_rate is None else (prior_rate + r) / 2.0
            state["filter"] = None
            print(f"{day:5.1f} {action:<9} {tapinfo:>9} {pitch:9.2f} {ratio:7.3f} -> learned: empty ratio "
                  f"{curve.empty_ratio:.3f}, knots {[round(x, 3) for x in curve.shift]}, rate {prior_rate:.2f} kg/day")

        elif action == "weigh":
            kg = clamp(float(ev["kg"]), 0.0, FULL_KG)
            f = state["filter"] or GasFilter.start(kg, prior_rate, day)
            f.predict(day)
            f.update(kg, 0.1)
            state["filter"] = f
            print(f"{day:5.1f} {action:<9} {'':>9} {'':>9} {'':>7} {kg:9.1f} {'':>9} "
                  f"{f.kg:8.1f} +-{f.sigma:4.2f} {f.days_left():10.1f}  scale reading")
        else:
            print(f"unknown action: {action}")


DEFAULT_PLAN = [
    {"day": "0", "action": "new", "container": "cylinder1", "kg": ""},
    {"day": "26", "action": "check", "container": "cylinder2", "kg": ""},
]


# ---------------- Simulation (clearly NOT real data) ----------------
def simulate(seed=7):
    print("SIMULATION - made-up home, not real data. Its true curve differs from the app's default.")
    rnd = random.Random(seed)
    truth = Curve([1.0, 0.97, 0.88, 0.60, 0.0], 1.235, 0)
    curve, prior_rate, true_rate = Curve(), FULL_KG / 30.0, 0.50
    print(f"{'cyl':>3} {'sound-only error':>17} {'blended error':>14} {'blended <4 kg':>14} {'days-left error (last 10 d)':>28}")
    for cyl in range(1, 5):
        kg_true, day = FULL_KG, 0.0
        f = GasFilter.start(FULL_KG, prior_rate, 0.0)
        pts, e_s, e_f, n, e_low, n_low, e_d, n_d = [], 0.0, 0.0, 0, 0.0, 0, 0.0, 0
        while True:
            kg_true = max(0.0, kg_true - max(0.0, true_rate * 0.5 + rnd.gauss(0, 0.12)))
            day += 0.5
            if kg_true <= 0:
                break
            ratio = truth.ratio_from_kg(kg_true) + rnd.gauss(0, 0.003)
            pts.append((day, ratio))
            zs = curve.kg_from_ratio(ratio)
            f.predict(day)
            f.update(zs, curve.sound_sigma_kg(ratio))
            e_s += abs(zs - kg_true); e_f += abs(f.kg - kg_true); n += 1
            if kg_true < 4:
                e_low += abs(f.kg - kg_true); n_low += 1
            if kg_true / true_rate < 10:
                e_d += abs(f.days_left() - kg_true / true_rate); n_d += 1
        end_ratio = truth.ratio_from_kg(0.0) + rnd.gauss(0, 0.003)
        print(f"{cyl:>3} {e_s/n:14.2f} kg {e_f/n:11.2f} kg {e_low/max(n_low,1):11.2f} kg {e_d/max(n_d,1):24.1f} days")
        curve = curve.learn_cylinder(pts, day, end_ratio, FULL_KG)
        prior_rate = (prior_rate + FULL_KG / day) / 2
    print("learned knots:", [round(x, 3) for x in curve.shift], " truth: [1, 0.97, 0.88, 0.6, 0]")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("taps", nargs="?", help="taps.csv from Data mode")
    ap.add_argument("--plan", help="plan.csv (day,action,container,kg)")
    ap.add_argument("--usual-days", type=float, default=30.0, help="days a cylinder usually lasts (default 30)")
    ap.add_argument("--simulate", action="store_true", help="run the 4-cylinder SIMULATION instead")
    a = ap.parse_args()
    if a.simulate:
        simulate()
        return
    if not a.taps:
        ap.error("give taps.csv, or use --simulate")
    taps = load_taps(a.taps)
    print("Containers in file:", {k: len(v) for k, v in taps.items()})
    if a.plan:
        with open(a.plan, newline="") as f:
            plan = list(csv.DictReader(f))
    else:
        plan = DEFAULT_PLAN
        print("Default demo plan: day 0 new = cylinder1, day 26 check = cylinder2 "
              "(two DIFFERENT real cylinders; a logic demo, not an accuracy test)")
    replay(taps, plan, a.usual_days)


if __name__ == "__main__":
    sys.exit(main())
