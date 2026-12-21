# PooraGas

**Book your gas only when you need it.**
Your phone and a spoon tell you how much cooking gas is left in a steel LPG cylinder: kg left, days left and when to book. Fully offline. Spoken in Hindi or English. No device to buy.

Team Axhhed (Aaryan Singh) · iQOO Builders Cup 2026, Round 2 · Open Innovation

| ⬇ **[Download the APK](release/PooraGas.apk)** | 📊 **[Pitch deck (PDF)](docs/pitch-deck/PooraGas-Round2-pitch-deck.pdf)** | 📱 **[App screens and design](docs/UI.md)** | 🎬 **[Video script](docs/video-script.md)** |
| --- | --- | --- | --- |

![PooraGas pitch deck cover](docs/images/deck-cover.png)

---

## Verify it in 2 minutes

**On a phone** (Android 8+; no login, no account, no internet):

1. Install [`release/PooraGas.apk`](release/PooraGas.apk). Allow "install unknown apps" and the microphone.
2. Put the phone on the floor near a steel 14.2 kg cylinder.
3. Press **New cylinder** on a full cylinder, then **Tap to check gas** and give 5 light taps with a steel spoon.
4. You get kg left ± uncertainty, days left and a "Refill by" date, spoken aloud. Turn on airplane mode: it works the same.

**On a laptop** (Python 3, standard library only, nothing to install):

```
python3 python/replay_gasbrain.py data/taps.csv     # the app's maths on our real recorded taps
python3 python/replay_gasbrain.py --simulate        # four-cylinder simulation
```

---

## The problem (2026)

- India has **33.13 crore** domestic LPG consumers, including **10.58 crore** Ujjwala (PMUY) connections (Lok Sabha, as on 1 Jul 2026). A steel 14.2 kg cylinder has **no gauge**.
- During the 2026 supply crunch the oil companies told families: *"Book only when required."* At the same time a **25-day minimum gap** between bookings applies to every customer, rural and urban, and deliveries ran **11–12 days** late in Faridkot and **30+ days** in some cities.
- **Book late, you run out. Book early, you are blocked.** No family can see when booking is actually required.
- **Short cylinders cost money.** In a Bhopal raid (ANI, 9 Apr 2026), about 40 of 340 cylinders were short by 1–2.5 kg, and Indian Oil said the gas went missing after the cylinders left the plant. At the Mumbai price of ₹941.50, that is ₹66–166 per cylinder (our calculation).
- **Cylinders are here to stay.** Piped gas reaches 1.74 crore homes (PIB, as on 18 Aug 2026), about 5% of LPG's count, and NITI Aayog projects only ~20% of kitchens on piped gas even by 2070. Ujjwala homes averaged just **4.71 cylinders** each in 2025–26, and subsidised refills were cut from 9 to 4 a year in June 2026: these families plan every cylinder.

## How it works

1. **Tap.** One light flick with a steel spoon on a marked dot. A full cylinder rings low; an emptier one rings higher, like a glass of water.
2. **Listen.** The microphone records at **48 kHz** (unprocessed source). A Hann-windowed FFT finds the ring's pitch. A tap is skipped if the phone moved (accelerometer), the ring was too short, or the sound was not a cylinder ring. At least 3 of 5 taps must agree within 1.5%.
3. **Know.** The pitch is compared with *this cylinder's own full pitch* (saved when a new cylinder arrives) through a fill curve, then combined with the home's learned daily use in a **Kalman filter**. Output: **kg left ± uncertainty, days left, a "Refill by" date**, spoken in Hindi or English. If sound and usage disagree strongly, the app trusts the sound.

```mermaid
flowchart LR
    A[5 spoon taps] --> B[Mic 48 kHz<br/>Hann window + FFT]
    M[Accelerometer] --> C
    B --> C[Tap check<br/>motion · decay · band · 3 of 5 agree]
    C --> D[Pitch ratio vs this<br/>cylinder's full pitch]
    D --> E[Fill curve<br/>learned per home]
    U[Daily-use history] --> F
    E --> F[Kalman filter<br/>kg ± uncertainty]
    F --> G[kg left · days left · Refill by<br/>spoken Hindi / English]
    W[Weigh check · Gas finished] -.learns.-> E
    W -.learns.-> U
    K[Camera + ML Kit on-device OCR] --> H[Collar test date]
    D --> I[Delivery Check<br/>vs past full cylinders]
```

### What runs on the phone (and what doesn't)

Everything runs on the phone. There is **no server, no cloud model and no internet permission**: [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) removes `INTERNET` and `ACCESS_NETWORK_STATE` even if a library asks for them.

| Part | Where | What it is |
| --- | --- | --- |
| Pitch detection | [`GasActivity.kt`](app/src/main/java/com/pooragas/datacollector/GasActivity.kt) | Signal processing: 48 kHz audio, Hann window, FFT, lowest of 3 peaks in 500–1,200 Hz |
| Tap quality check | `GasActivity.kt` | Rules on phone motion (accelerometer), ring decay, frequency band, agreement between taps |
| Gas estimate | [`GasBrain.kt`](app/src/main/java/com/pooragas/datacollector/GasBrain.kt) | Fill curve + Kalman filter. It learns each home's curve and daily use from weigh checks and finished cylinders. No training data or cloud needed |
| Collar-code reading | `GasActivity.kt` | Google **ML Kit on-device text recognition**: the only trained model in the app |
| Voice | Android TextToSpeech | Offline Hindi (hi-IN) and English (en-IN) |
| Reminders | [`RefillAlert.kt`](app/src/main/java/com/pooragas/datacollector/RefillAlert.kt) | AlarmManager notification before the refill date |

## Features

| Feature | What it does |
| --- | --- |
| Check gas | 5 taps → kg left, ±, days left, "Refill by" date; skipped taps flash red and are explained |
| Learns each home | Full pitch per cylinder, daily use per home; improves with every finished cylinder and weighing |
| Refill alert | Reminder to book in time for the agency's lead time |
| **Delivery Check** | Before accepting a new cylinder: compares its ring with the home's past full cylinders. If it sounds lighter, it advises asking the delivery person to weigh it (HPCL: a cylinder off by more than 150 g can be refused) |
| Safety-date scan | Camera reads the collar test code (e.g. A-27) on-device and warns if the test date has passed |
| Weigh check | An optional scale reading sharpens the estimate |
| History + Share | Saved checks and a shareable report for the gas agency |
| First-run guide | 4 illustrated cards, read aloud in Hindi or English |
| Safe by design | "Approximate estimate" on screen, steel cylinders only (composite cylinders are blocked), "cannot smell gas: call 1906" |

**Phone hardware used:** microphone, accelerometer, vibration motor, camera, speaker (offline text-to-speech), notifications.

---

## Evidence

### Published research

| Source | Finding |
| --- | --- |
| Miranda, University of Aveiro (2018), *Monitoring system for gas cylinders* | Cylinder level from its resonant frequency: **863.3 → 1013 → 1058 Hz**, full → half → empty (hammer tap, Behringer ECM8000 mic, MATLAB). Full → empty: **+22.6%** (our calculation from their table) |
| Wu et al., *Journal of Sensors* (2016) | An apparatus that senses a near-empty pressurized gas cylinder from its vibration |
| Jundt et al., *J. Acoust. Soc. Am.* (2006) | Partly filled wine glasses: more liquid, lower ring |
| Cruz, University of Aveiro (2021) | IoT telemetry: a gas bottle's level from its vibration |

### Our real measurements

OnePlus Nord CE 4, unprocessed mic at 48 kHz, one home, 17 Dec 2026. Pitch = lowest of the three recorded peaks in 500–1,200 Hz, the same rule the app uses. Recomputed directly from [`data/taps.csv`](data/taps.csv).

| Cylinder | Taps | Pitch range | Median |
| --- | --- | --- | --- |
| Full 14.2 kg (reference) | 6 | 632.73–632.79 Hz | 632.755 Hz |
| Nearly empty spare (~1 kg, estimated) | 12 | 789.47–798.83 Hz | 789.63 Hz |

- **Repeatable:** the first five taps on the full cylinder fall within **0.05 Hz** (632.73–632.77 Hz).
- **Clear signal:** full → nearly empty raised the pitch by **157 Hz (+24.8%)**, the same direction and a similar size as the Aveiro study (+22.6%).
- **The right sensor:** Android 12+ caps app motion sensors at 200 Hz, too slow for a 630–790 Hz ring. The microphone is not.
- **Replay of the app's maths on these taps** (`replay_gasbrain.py data/taps.csv`): from sound alone, the spare reads **0.3 kg** left and triggers a **refill alert**. Our hand estimate was about 1 kg (not weighed).

Real phone screens from the first test build (19 Dec 2026, before the UI restyle): calibration on the full cylinder, and the collar code read on-device.

![Real phone screen: 14.2 kg ±0.7, about 30 days left, pitch 632.8 Hz; safety code C-31 OK, test due Sep 2031](docs/images/real-test-build-19dec.png)

### Simulated accuracy (synthetic data, clearly separate from the measurements above)

`replay_gasbrain.py --simulate` runs four cylinders in a made-up home whose true curve differs from the app's default, so the app has to learn it.

| Cylinder | Average kg error | Error when under 4 kg left | Days-left error (last 10 days) |
| --- | --- | --- | --- |
| 1 (no learning yet) | 1.03 kg | 0.52 kg | 1.2 days |
| 2 | 0.96 kg | 0.95 kg | 2.5 days |
| 3 | 0.76 kg | 0.73 kg | 1.4 days |
| 4 | 0.83 kg | 1.16 kg | 2.6 days |

About **1 kg** on the first cylinder and about **0.7–0.8 kg** once it has learned from finished cylinders. It is an estimate, not a weighing scale, and the app says so on screen.

### Note on the data file

File names in `taps.csv` carry the value that was in Data mode's "fill" box when recording (`f11.2`, `f14.2`), which was not the cylinder's real state. The `fill_level` column holds the corrected state: `cylinder1` = full 14.2 kg, `cylinder2` = about 1 kg (estimated, not weighed). Pitch values are unchanged.

---

## Proposed business model

PooraGas costs almost nothing to run: all processing happens on the phone, so there is **no server cost per family**. Proposed routes, not yet agreed with any partner:

| Route | Who pays | Value to them |
| --- | --- | --- |
| Free consumer app | No one: free for families | Fewer run-outs, booking at the right time, a check against short cylinders |
| SDK inside existing LPG booking apps (IndianOil, HPCL, BPCL) | Oil marketing companies (licence) | Puts their own "book only when required" advice into practice; smoother, better-timed demand |
| Delivery Check for distributors | LPG distributors | Fewer short-weight disputes at the door |
| Rural deployment | CSR budgets, Ujjwala programme partners, NGOs | A zero-hardware planning tool for households that ration LPG |

## Proposed field test

1. Record each prediction **before** an independent weighing.
2. Follow the same cylinders as they empty, on several phones, including low-cost ones.
3. Compare PooraGas with a usage-only forecast (days since delivery).
4. Report average kg error, error when under 4 kg left, and how many days early or late the refill warning came.
5. Pilot with one LPG distributor: do reminders reduce emergency refill requests per 100 households?

---

## Build from source

Requirements: Android Studio (recent), an Android phone with API 26+ (Android 8.0).

1. Clone the repo and open the folder in Android Studio (included Gradle wrapper: Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, JDK 17).
2. **Build → Generate App Bundles or APKs → Generate APKs**, or **Run** on a phone (an emulator has no cylinder to hear).
3. On first launch, follow the guide, then press **New cylinder** on a full cylinder.

Data mode (the tap recorder used to build `data/taps.csv`) opens with a long-press on the PooraGas title.

## Repository layout

```
release/PooraGas.apk          installable app (Android 8+)
app/src/main/java/com/pooragas/datacollector/
  GasActivity.kt              main screen: listening, checks, Delivery Check, safety scan, history
  GasBrain.kt                 fill curve + Kalman filter (kg, daily use, learning)
  RefillAlert.kt              refill reminders
  GuideActivity.kt            first-run guide
  HowItWorksActivity.kt       how it works + accuracy note
  PremiumViews.kt             gauge, tap dots and other views
  MainActivity.kt             Data mode (tap recorder + analyser)
data/taps.csv                 18 real recorded taps
python/replay_gasbrain.py     offline replay of the app's maths + simulation
python/analyze.py             early analysis of Data mode recordings
docs/pitch-deck/              16-slide pitch deck (PDF) + speaker notes
docs/UI.md                    screens, design system, spoken lines
docs/video-script.md          demo video script
docs/images/                  deck cover, design, real screenshots, research chart
font-licenses/                OFL licences for the bundled fonts
```

## Privacy and safety

- No account, no internet permission, no analytics: every reading stays on the phone.
- PooraGas cannot smell gas. If you smell gas: turn the regulator off, don't operate any switch or light a flame, open doors and windows, and call **1906** (24x7 LPG emergency helpline) from outside.

## Sources

Lok Sabha answers (consumers as on 1 Jul 2026; USQ 734, 23 Jul 2026); Newslaundry (30 Jun 2026); PIB Backgrounder (13 Sep 2026); The Core (31 Mar 2026), citing NITI Aayog (Feb 2026); oil marketing companies' advisory (Gulf News, Mar 2026); Business Today (26 Oct 2026); Oneindia and The Tribune (Apr 2026); ANI (9 Apr 2026); HPCL FAQ; PIB (24 Jun 2019); Miranda, University of Aveiro (2018); Wu et al., Journal of Sensors (2016); Jundt et al., JASA (2006); Cruz, University of Aveiro (2021); Android 12 sensor rate limits (developer.android.com).

## Licences

Fonts: SIL Open Font License (see `font-licenses/`). ML Kit: Google's terms for ML Kit.
