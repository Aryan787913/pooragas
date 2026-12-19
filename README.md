# PooraGas

**Book your gas only when you need it.**
Your phone and a spoon tell you how much cooking gas is left in a steel LPG cylinder: kg left, days left and when to book. Offline. In Hindi. No device to buy.

Team Axhhed (Aaryan Singh) · iQOO Builders Cup 2026, Round 2 · Open Innovation

---

## The problem

India has **33.13 crore** domestic LPG connections (Lok Sabha, 1 Jul 2026), and a steel 14.2 kg cylinder has no gauge. In 2026 the oil companies asked families to **"book only when required"**, while a **25-day minimum gap** between bookings applies to everyone and deliveries were delayed by days or weeks. No family can see when booking is actually required.

Piped gas reaches only **1.74 crore** homes (PIB, Sep 2026), about 5% of LPG homes. Villages, the **10.58 crore Ujjwala (PMUY)** homes and renters will stay on cylinders for years. Ujjwala homes took just **4.71 cylinders each in 2025–26** (Lok Sabha USQ 734, 23 Jul 2026), and subsidised refills were cut from 9 to 4 a year in June 2026.

## How it works

1. **Tap.** One light flick with a steel spoon on a marked dot on the cylinder. A full cylinder rings low; an emptier one rings higher.
2. **Listen.** The microphone records at 48 kHz. A Hann-windowed FFT finds the ring's pitch. Taps are rejected if the phone moved (accelerometer), the ring was too short, or the sound was not a cylinder ring.
3. **Know.** The pitch is compared with *this cylinder's own full pitch* (saved once when a new cylinder arrives) through a fill curve, then blended with the home's learned daily use in a small Kalman filter. Output: **kg left ± uncertainty, days left, a "Refill by" date**, spoken in Hindi or English. If sound and usage disagree strongly, the app trusts the sound.

## Features

| Feature | What it does |
| --- | --- |
| Check gas | 5 taps → kg left, ±, days left, refill date; skipped taps are shown and explained |
| Learns each home | Full pitch per cylinder, daily use per home, better with every cylinder and weighing |
| Refill alert | Reminder to book in time, with the agency's lead time |
| Delivery Check | Before accepting a new cylinder: compares its ring with the home's past full cylinders and, if it sounds lighter, advises asking the delivery person to weigh it (HPCL: a cylinder off by more than 150 g can be refused) |
| Safety-date scan | Camera + on-device ML Kit text recognition reads the collar test code (e.g. A-27) and warns if overdue |
| Weigh check | Optional luggage-scale reading corrects the estimate |
| History + Share | Saved checks, a trend line, a shareable report |
| First-run guide | 4 illustrated cards, read aloud, Hindi/English |
| Honest by design | "Approximate estimate" on screen, accuracy page, steel cylinders only, "cannot smell gas: call 1906" |

**Phone sensors used:** microphone, accelerometer, vibration motor, camera, offline text-to-speech, notifications. **The app has no internet permission** and no account; all data stays on the phone.

## Evidence

| Source | Finding |
| --- | --- |
| Miranda, University of Aveiro (2018) | LPG cylinder level from its resonant frequency: 863.3 → 1013 → 1058 Hz, full → half → empty (lab microphone + MATLAB) |
| Wu et al., *Journal of Sensors* (2016) | Vibration model of a pressurized cylinder; apparatus that detects a near-empty cylinder |
| Jundt et al., *J. Acoust. Soc. Am.* (2006) | Liquid inside a vessel lowers its ringing pitch |
| **Our data** (OnePlus Nord CE 4, 17 Dec 2026) | Full 14.2 kg cylinder: 632.75 Hz median (first 5 taps 632.73–632.77 Hz; all 6 within 0.06 Hz). Nearly empty spare (~1 kg, estimated, not weighed): 789.63 Hz. Rise +24.8% (Aveiro full → empty: +22.6%, our calculation) |

Why the microphone: Android caps motion sensors near 200 Hz for apps, far below the 630–790 Hz ring.

## Accuracy and limits

- **An estimate, not a scale.** In our replay simulation the kg error was about **1 kg** on the first cylinder and about **0.7 kg** after learning from one finished cylinder (about 30% better). Most precise above half full.
- **Tested so far:** 2 cylinders, 1 phone, 1 home. Not yet tested in villages or on low-cost phones.
- **Delivery Check is a warning:** full cylinders can ring slightly differently; the scale decides.
- **Steel 14.2 kg cylinders only.** Composite cylinders must never be tapped; the app blocks them.
- It helps families plan; it does not change the price of LPG.

## Build and run

Requirements: Android Studio (recent), Android device with API 26+ (Android 8.0).

1. Clone the repo and open the folder in Android Studio (it uses the included Gradle wrapper, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, JDK 17).
2. Fonts are included in `app/src/main/res/font/` (Sora, Inter, Noto Sans Devanagari; OFL licences in `font-licenses/`).
3. **Build → Assemble Project**, then **Run** on a phone (an emulator has no real cylinder to hear).
4. On first launch, follow the guide, then press **New cylinder** on a full cylinder.

Data mode (for collecting tap recordings) opens with a long-press on the PooraGas title.

## Repository layout

```
app/src/main/java/com/pooragas/datacollector/
  GasActivity.kt        main screen: listening, checks, delivery check, safety scan, history
  GasBrain.kt           fill curve + Kalman filter (kg, daily use)
  RefillAlert.kt        refill reminders
  GuideActivity.kt      first-run guide
  HowItWorksActivity.kt how it works + accuracy note
  PremiumViews.kt       gauge, tap dots and other presentation views
  MainActivity.kt       Data mode (tap recorder + analyser)
python/replay_gasbrain.py   offline replay of the app's maths on recorded taps
python/analyze.py           early analysis of Data mode recordings
docs/                       early data-collection setup notes
font-licenses/              OFL licences for the bundled fonts
data/taps.csv               recorded taps (see below)
```

## Data and replay

`data/taps.csv` holds the recorded taps (pitch, decay, device, distance). Replay the app's logic offline:

```
python python/replay_gasbrain.py data/taps.csv
python python/replay_gasbrain.py --simulate
```

## Safety

PooraGas cannot smell gas. If you smell gas: turn the regulator off, don't operate any switch or light a flame, open doors and windows, and call **1906** (24x7 LPG emergency helpline) from outside.

## Sources

Lok Sabha answers (1 Jul 2026; USQ 734, 23 Jul 2026); Newslaundry (30 Jun 2026); PIB Backgrounder (13 Sep 2026); PNGRB CGD MIS report (Sep 2026); The Core (31 Mar 2026); oil marketing companies' advisory (Gulf News, Mar 2026); Business Today (26 Oct 2026); HPCL FAQ; PIB (24 Jun 2019); Miranda, University of Aveiro (2018); Wu et al., Journal of Sensors (2016); Jundt et al., JASA (2006).

## Licences

Fonts: SIL Open Font License (see `font-licenses/`). ML Kit: Google's terms for ML Kit.
