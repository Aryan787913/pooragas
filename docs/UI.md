# PooraGas – app screens and design

![Main screen design](images/main-screen-design.png)

_Design render of the main screen with sample values (8.4 kg, 18 days), not a reading._

## Design system ("Ember glass")

| Token | Colour | Use |
| --- | --- | --- |
| `pg_bg` | `#0E0A08` | Background (warm near-black) |
| `pg_text` | `#FFF7ED` | Main text (cream) |
| `pg_orange` | `#FB923C` | Accents, gauge fill |
| `pg_orange_deep` | `#EA580C` | Main button |
| `pg_amber` | `#F59E0B` | Warnings |
| `pg_green` | `#4ADE80` | "Good" states, tick after 5 taps |
| `pg_glass` | 8% white | Glass cards and tiles |

Fonts: **Sora** (headings, numbers), **Inter** (body), **Noto Sans Devanagari** (Hindi). All bundled, SIL Open Font License.

## Screens

### 1. Main screen (`GasActivity`, `activity_gas.xml`)
- Header: **PooraGas** title (long-press opens Data mode) and a settings button.
- **Gas left** card: glass cylinder gauge, kg count-up, ± uncertainty, days left, "Refill by" date, and the line *"Approximate estimate, not a weighing scale"*. An ⓘ button opens How it works.
- **Tap to check gas** button, 5 tap dots (a skipped tap flashes red for 0.6 s, a tick appears after 5 good taps), status line, Cancel and ? (guide) buttons.
- **Delivery check** wide tile: "New cylinder at the door? Check before you take it."
- 2×2 tiles: **New cylinder**, **Gas finished**, **Safety scan**, **Book refill**.
- Safety code line, **Recent checks** history, **Share report for gas agency**.
- Bottom sheet (settings button): **Weigh check** (scale reading minus TW = gas inside), voice and language (हिंदी / English), usual days per cylinder, **How to tap (guide)**.

### 2. First-run guide (`GuideActivity`)
![First-run guide](images/first-run-guide.png)

Four swipeable cards, read aloud in Hindi or English: **What you need** (phone + steel spoon), **Where to tap** (one marked dot on the lower body), **How to tap** (a light flick), **Where to put the phone** (on the floor near the cylinder). Opens automatically on first launch.

### 3. How it works (`HowItWorksActivity`)
The 3 steps (Tap, Listen, Know); the accuracy note (about 1 kg at first, about 0.7 kg after learning from one finished cylinder, from simulation); the Delivery Check note; steel cylinders only; privacy (no internet permission, data stays on the phone); gas-leak card with the **1906** helpline. Hindi/English toggle.

### 4. Delivery Check (flow inside the main screen)
5 taps → compared with this home's past full cylinders → "Now check the safety date" (scan collar or skip) → result spoken and shown: *sounds full* or *sounds lighter than usual – ask the delivery person to weigh it*, with Share.

### 5. Data mode (`MainActivity`)
Tap recorder and analyser used to collect `data/taps.csv`.

## What the app says (spoken result)
- Hindi: "लगभग X किलो गैस बची है। लगभग Y दिन चलेगी।"
- English: "About X kilos of gas left. About Y days to go."
- Low gas: "गैस कम है। अभी रिफिल बुक करें।"

## Feature test status (19 Dec 2026)
- **Tested on the phone:** calibrate on a full cylinder, check gas, kg + days, collar scan.
- **Built, not yet tested on a cylinder:** refill-by date and reminder, Hindi voice, phone-moved rejection, Delivery Check, airplane mode, sound/usage mismatch fix.
- **Not built:** shoulder-tap rejection.
- **Recorded so far:** 18 taps on 2 real Indian cylinders (full and nearly empty), 1 phone. Next: a field test across many homes, cylinders and low-cost phones, starting in villages.
