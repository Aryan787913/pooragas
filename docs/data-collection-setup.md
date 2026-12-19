# Early data-collection setup (Data mode)

_Notes from the first phase, when the app only recorded probes. The main PooraGas screen is described in the README._


Mic-only. One press records 3 probes (noise + 0.5 s sweep 200 Hz->8 kHz + ring-out)
and saves a .wav plus a row in probes.csv.

## 1. Make the project in Android Studio
1. New Project -> **Empty Views Activity** (Kotlin). Not "Empty Activity" (that's Compose).
2. Name: `PooraGas Data`. Package name: `com.pooragas.datacollector` (must match the files).
3. Minimum SDK: **API 26 (Android 8.0)**. Finish, let it build once.

## 2. Drop in these files (replace what's there)
- `app/src/main/java/com/pooragas/datacollector/MainActivity.kt`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/AndroidManifest.xml`   (keep your project's own icon lines if they differ)

If the package name you chose is different, change the first line of MainActivity.kt
and the package in AndroidManifest to match.

## 3. Theme note
The manifest uses `Theme.Material3.DayNight.NoActionBar`. A fresh Empty Views Activity
project already includes Material3. If the build complains about the theme, open
`app/src/main/res/values/themes.xml` and use the theme name already defined there instead.

## 4. Put it on your OnePlus Nord CE 4
1. On the phone: Settings -> About phone -> tap **Build number** 7 times.
2. Settings -> System -> Developer options -> turn on **USB debugging**.
3. Plug the phone in by USB. Tap **Allow** on the "Allow USB debugging?" popup.
4. In Android Studio, the phone appears in the device dropdown (top bar). Pick it.
5. Press the green **Run** arrow. The app installs and opens.

If the phone doesn't show up: unplug/replug, try a different cable, and make sure
the USB mode is "File transfer", not "Charging only".

## 5. Collect data
For each spot on a container (bottle, dabba, bucket, then the real cylinder):
1. Pick **Liquid** or **Gas / air**, type the height in cm (optional).
2. Press the phone flat on the spot, hold still, tap **Record 3 probes**.
3. Move to the next spot and repeat.

Aim for 600+ probes across 4+ containers, and at least a third on the real cylinder.

## 6. Pull the data to your laptop
```
adb pull /sdcard/Android/data/com.pooragas.datacollector/files ./data
```
(adb is inside the Android Studio SDK: platform-tools folder. Add it to PATH,
or run it from there.)

## 7. See if liquid and gas differ
```
pip install numpy scipy matplotlib
python analyze.py ./data
```
Two plots open. If the liquid and gas lines **clearly separate**, the sound method
works - keep going. If they sit on top of each other, switch to spoon-tap mode
(same app, just tap next to the phone with a spoon instead of the sweep).
