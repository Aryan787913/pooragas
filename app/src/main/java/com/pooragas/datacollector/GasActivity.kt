package com.pooragas.datacollector

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * PooraGas - the real app. Everything runs on the phone, no internet.
 *
 *  Check gas ........ 5 spoon taps -> pitch -> kg left + days left (mic + on-phone maths)
 *  New cylinder ..... saves this cylinder's "full" pitch, warns if it sounds short-filled
 *  Safety scan ...... camera reads the test-due code (A-27 etc.) and TW, offline text reading
 *  Weigh check ...... scale reading - TW = real kg; the app learns this cylinder's curve
 *  Haptics .......... buzz = tap now, tick = tap heard, double = done, long = warning
 *  Steady check ..... accelerometer throws away taps if the phone was moved
 *  Tap checker ...... ignores clanks/noise and taps that don't agree with the others
 *  History .......... every check saved; "Share report" sends it to the gas agency
 *  Delivery check ... before taking a new cylinder: does it ring like your past full ones,
 *                     and is its safety test date OK? Never changes the cylinder in use.
 */
class GasActivity : AppCompatActivity(), TextToSpeech.OnInitListener, SensorEventListener {

    // ---------- Calibration ----------
    // ratio = pitch now / pitch when full. It rises as gas is used.
    // Curve shape from published cylinder data:
    //   Wu et al. 2016 (J. Sensors, doi 10.1155/2016/5027916): ratio ~1.2 at 1/4 full, ~1.22 empty
    //   Univ. of Aveiro thesis (9 kg LPG cylinder): 863 Hz full, 1013 half, 1058 empty
    //   Our own taps: 14.2 kg full = 632.75 Hz, nearly empty = 789.6 Hz (ratio 1.248)
    private val FULL_KG = 14.2
    private val REF_FULL_HZ = 632.75
    // The curve itself lives in GasBrain.kt and is LEARNED per home (starts from the data above).
    private val DAY_MS = 86_400_000.0
    private val SHORT_FILL_RATIO = 1.03
    private val SHORT_FILL_KG = 14.05      // 14.2 kg minus the allowed 150 g
    // ---------- App settings ----------
    private val TAPS_NEEDED = 5
    private val ALERT_DAYS = 3.0           // warn when even the pessimistic estimate is this low
    private val NOTIF_CODE = 202
    private val TIMEOUT_S = 60
    private val AGREE_PCT = 1.5            // taps must be within 1.5% of each other
    private val MIN_DECAY_MS = 15.0        // a real cylinder rings; a clank dies at once
    private val MOVE_THRESHOLD = 2.5f      // m/s^2 away from gravity = phone moved
    private val NOISY_RMS = 800.0
    // ---------- Tap detection ----------
    private val SAMPLE_RATE = 48000
    private val TAP_PRE_MS = 20
    private val TAP_POST_MS = 1500
    private val TRIGGER_MIN = 2500
    private val TRIGGER_RATIO = 8.0
    private val COOLDOWN_MS = 400
    private val PERM_CODE = 201
    // ---------- Haptic patterns (off, on, off, on ... in ms) ----------
    private val BUZZ_START = longArrayOf(0, 120)
    private val BUZZ_TICK = longArrayOf(0, 35)
    private val BUZZ_DONE = longArrayOf(0, 60, 90, 60)
    private val BUZZ_WARN = longArrayOf(0, 700)

    private val prefs by lazy { getSharedPreferences("pooragas", Context.MODE_PRIVATE) }
    private val sensorManager by lazy { getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? by lazy {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
        } catch (_: Exception) { null }
    }

    private lateinit var kgText: TextView
    private lateinit var gauge: ProgressBar
    private lateinit var daysText: TextView
    private lateinit var detailText: TextView
    private lateinit var statusText: TextView
    private lateinit var safetyText: TextView
    private lateinit var historyText: TextView
    private lateinit var checkBtn: Button
    private lateinit var newBtn: Button
    private lateinit var finishBtn: Button
    private lateinit var scanBtn: Button
    private lateinit var weighBtn: Button
    private lateinit var bookBtn: Button
    private lateinit var shareBtn: Button
    private lateinit var dataBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var helpBtn: Button
    private lateinit var deliveryBtn: Button

    /** Sound result of a Delivery check, waiting for the collar scan. */
    private class DeliverySound(val pitch: Double, val ratio: Double?, val light: Boolean, val first: Boolean)
    private var delivery: DeliverySound? = null
    private var firstRunPending = false

    // First-run guide (also opened from Settings and from "?" while listening)
    private val guideLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The guide may have switched the language: match the radio buttons to it.
        if (prefs.getString("lang", "hi") == "en") langGroup.check(R.id.radioEnglish)
        else langGroup.check(R.id.radioHindi)
        if (firstRunPending) {
            firstRunPending = false
            firstRunChecks()
        }
    }
    private lateinit var langGroup: RadioGroup
    private lateinit var usualDaysEdit: EditText
    private lateinit var bookingEdit: EditText
    private lateinit var scaleEdit: EditText
    private lateinit var twEdit: EditText

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var measuring = false
    @Volatile private var cancelled = false
    @Volatile private var lastMoveMs = 0L
    @Volatile private var lastBuzzMs = 0L
    private var photoUri: Uri? = null

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) readSafetyCode(uri)
        else {
            setStatus("No photo taken.")
            if (delivery != null) finishDelivery(null, null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gas)

        kgText = findViewById(R.id.kgText)
        gauge = findViewById(R.id.gauge)
        daysText = findViewById(R.id.daysText)
        detailText = findViewById(R.id.detailText)
        statusText = findViewById(R.id.statusText)
        safetyText = findViewById(R.id.safetyText)
        historyText = findViewById(R.id.historyText)
        checkBtn = findViewById(R.id.checkBtn)
        newBtn = findViewById(R.id.newBtn)
        finishBtn = findViewById(R.id.finishBtn)
        scanBtn = findViewById(R.id.scanBtn)
        weighBtn = findViewById(R.id.weighBtn)
        bookBtn = findViewById(R.id.bookBtn)
        shareBtn = findViewById(R.id.shareBtn)
        dataBtn = findViewById(R.id.dataBtn)
        langGroup = findViewById(R.id.langGroup)
        usualDaysEdit = findViewById(R.id.usualDaysEdit)
        bookingEdit = findViewById(R.id.bookingEdit)
        scaleEdit = findViewById(R.id.scaleEdit)
        twEdit = findViewById(R.id.twEdit)

        usualDaysEdit.setText(prefs.getString("usualDays", "30"))
        bookingEdit.setText(prefs.getString("bookingNumber", ""))
        twEdit.setText(prefs.getString("tw", ""))
        if (prefs.getString("lang", "hi") == "en") langGroup.check(R.id.radioEnglish)
        else langGroup.check(R.id.radioHindi)
        langGroup.setOnCheckedChangeListener { _, id ->
            prefs.edit().putString("lang", if (id == R.id.radioEnglish) "en" else "hi").apply()
            applyLanguage()
        }

        tts = TextToSpeech(this, this)

        checkBtn.setOnClickListener { startMeasure(isNewCylinder = false) }
        newBtn.setOnClickListener { startMeasure(isNewCylinder = true) }
        finishBtn.setOnClickListener { startMeasure(isNewCylinder = false, finished = true) }
        deliveryBtn = findViewById(R.id.deliveryBtn)
        deliveryBtn.setOnClickListener { startMeasure(isNewCylinder = false, deliveryCheck = true) }
        findViewById<View>(R.id.infoBtn).setOnClickListener {
            guideLauncher.launch(Intent(this, HowItWorksActivity::class.java))
        }
        scanBtn.setOnClickListener { startSafetyScan() }
        weighBtn.setOnClickListener { weighCheck() }
        bookBtn.setOnClickListener { bookRefill() }
        shareBtn.setOnClickListener { shareReport() }
        dataBtn.setOnClickListener { startActivity(Intent(this, MainActivity::class.java)) }
        // Data mode is hidden: long-press the PooraGas title to open it.
        findViewById<TextView>(R.id.titleText).setOnLongClickListener {
            if (!measuring) startActivity(Intent(this, MainActivity::class.java))
            true
        }
        cancelBtn = findViewById(R.id.cancelBtn)
        cancelBtn.setOnClickListener {
            cancelled = true
            measuring = false   // the tap loop checks this and stops
        }
        helpBtn = findViewById(R.id.helpBtn)
        helpBtn.setOnClickListener { openGuide() }
        findViewById<Button>(R.id.guideBtn).setOnClickListener { openGuide() }

        showLastResult()
        showSafety()
        showHistory()
        if (prefs.getBoolean("guideSeen", false)) {
            firstRunChecks()
        } else {
            // Very first launch: show how to tap, then the usual first-run questions.
            firstRunPending = true
            guideLauncher.launch(Intent(this, GuideActivity::class.java))
        }
    }

    private fun firstRunChecks() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIF_CODE)
        }
        askCylinderType()
    }

    private fun openGuide() {
        if (measuring) {
            cancelled = true
            measuring = false
        }
        guideLauncher.launch(Intent(this, GuideActivity::class.java))
    }

    // ================= Steel only (first-run question) =================

    /** Composite (see-through) cylinders must not be hit, and their level is visible anyway. */
    private fun askCylinderType() {
        when (prefs.getString("cylinderType", null)) {
            "steel" -> return
            "composite" -> { blockComposite(); return }
        }
        AlertDialog.Builder(this)
            .setTitle("What is your cylinder made of?")
            .setMessage("Most home cylinders are steel (red metal). Composite cylinders are light and see-through.")
            .setCancelable(false)
            .setPositiveButton("Steel") { _, _ ->
                prefs.edit().putString("cylinderType", "steel").apply()
            }
            .setNegativeButton("Composite") { _, _ ->
                prefs.edit().putString("cylinderType", "composite").apply()
                blockComposite()
            }
            .show()
    }

    private fun blockComposite() {
        setButtons(false)
        setStatus("PooraGas works on steel cylinders only. Composite cylinders must not be hit, and you can see their gas level against the light.")
        AlertDialog.Builder(this)
            .setTitle("Steel cylinders only")
            .setMessage("PooraGas works on steel cylinders only. Please don't tap a composite cylinder.")
            .setCancelable(false)
            .setPositiveButton("I have a steel cylinder") { _, _ ->
                prefs.edit().putString("cylinderType", "steel").apply()
                setButtons(true)
                setStatus("Steel cylinder. Put the phone near it, press a button, then tap your marked spot.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onPause() {
        super.onPause()
        saveSettings()
        measuring = false
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    // ================= Voice =================

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) applyLanguage()
    }

    private fun isHindi() = langGroup.checkedRadioButtonId != R.id.radioEnglish

    private fun applyLanguage() {
        val t = tts ?: return
        if (!ttsReady) return
        val locale = if (isHindi()) Locale("hi", "IN") else Locale("en", "IN")
        val res = t.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            setStatus("Voice for this language is not installed. Settings -> Text-to-speech -> install the voice.")
        }
    }

    private fun speak(english: String, hindi: String) {
        if (!ttsReady) return
        applyLanguage()
        tts?.speak(if (isHindi()) hindi else english, TextToSpeech.QUEUE_ADD, null, "pg")
    }

    // ================= Haptics + steady check =================

    private fun buzz(pattern: LongArray) {
        lastBuzzMs = System.currentTimeMillis()
        try {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) {
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
        val g = sqrt(x * x + y * y + z * z)
        if (abs(g - SensorManager.GRAVITY_EARTH) > MOVE_THRESHOLD) {
            val now = System.currentTimeMillis()
            if (now - lastBuzzMs > 400) lastMoveMs = now   // ignore our own buzz
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ================= Measuring =================

    private fun startMeasure(isNewCylinder: Boolean, finished: Boolean = false, deliveryCheck: Boolean = false) {
        if (measuring) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), PERM_CODE)
            return
        }
        saveSettings()
        cancelled = false
        measuring = true
        setButtons(false)
        cancelBtn.visibility = View.VISIBLE
        helpBtn.visibility = View.VISIBLE
        lastMoveMs = 0L
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        setStatus("Put the phone down. After the buzz, tap your marked spot: 0 of $TAPS_NEEDED")
        buzz(BUZZ_START)
        thread {
            try {
                val stats = collectTaps(TAPS_NEEDED) { good, note ->
                    runOnUiThread {
                        setStatus("Tap your marked spot: $good of $TAPS_NEEDED" +
                            if (note.isNotEmpty()) "\n$note" else "")
                    }
                }
                val agreed = keepAgreeing(stats.pitches)
                runOnUiThread {
                    if (cancelled) {
                        setStatus("Cancelled. Press 'Tap to check gas' when you're ready.")
                    } else if (agreed.size < 3) {
                        buzz(BUZZ_WARN)
                        val why = when {
                            stats.moved > 0 -> "The phone moved during taps. Keep it still on the floor."
                            stats.pitches.size >= 3 -> "Taps did not agree. Tap the SAME marked spot every time, away from the weld line."
                            else -> "Not enough clear taps. Tap a little harder, closer to the phone."
                        }
                        setStatus(why)
                        speak("Please try again.", "कृपया फिर से कोशिश करें।")
                    } else {
                        buzz(BUZZ_DONE)
                        val pitch = median(agreed)
                        when {
                            deliveryCheck -> onDeliverySound(pitch)
                            finished -> onGasFinished(pitch, agreed.size)
                            isNewCylinder -> onNewCylinder(pitch, agreed.size)
                            else -> onCheckGas(pitch, agreed.size)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { setStatus("Error: ${e.message}") }
            } finally {
                sensorManager.unregisterListener(this)
                measuring = false
                runOnUiThread {
                    setButtons(true)
                    cancelBtn.visibility = View.GONE
                    helpBtn.visibility = View.GONE
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERM_CODE) {
            setStatus(
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
                    "Microphone allowed. Press the button again."
                else "Microphone permission is needed to hear the taps."
            )
        }
    }

    // ================= Brain storage (curve + Kalman filter + this cylinder's readings) =================

    private fun curve(): Curve = Curve.decode(prefs.getString("curve", null))
    private fun saveCurve(c: Curve) = prefs.edit().putString("curve", c.encode()).apply()
    private fun loadFilter(): GasFilter? = GasFilter.decode(prefs.getString("kf", null))
    private fun saveFilter(f: GasFilter) = prefs.edit().putString("kf", f.encode()).apply()

    /** kg per day: learned from past cylinders, else from "usual days". */
    private fun priorRate(): Double {
        val learned = prefs.getFloat("learnedRate", 0f).toDouble()
        if (learned > 0.05) return learned
        val usualDays = (prefs.getString("usualDays", "30") ?: "30").toDoubleOrNull()?.takeIf { it > 0 } ?: 30.0
        return FULL_KG / usualDays
    }

    private fun addRatioPoint(time: Long, ratio: Double) {
        val old = prefs.getString("ratios", "") ?: ""
        val e = String.format(Locale.US, "%d,%.5f", time, ratio)
        prefs.edit().putString("ratios", if (old.isEmpty()) e else "$old;$e").apply()
    }

    private fun loadRatioPoints(): List<Pair<Long, Double>> {
        val s = prefs.getString("ratios", "") ?: ""
        if (s.isEmpty()) return emptyList()
        return s.split(";").mapNotNull {
            val p = it.split(",")
            val t = p.getOrNull(0)?.toLongOrNull(); val r = p.getOrNull(1)?.toDoubleOrNull()
            if (t != null && r != null) Pair(t, r) else null
        }
    }

    /** Pitch -> ratio against a truly full cylinder (corrects for a cylinder that arrived short). */
    private fun measuredRatio(pitch: Double, c: Curve): Double {
        val savedFull = prefs.getFloat("fullPitch", 0f).toDouble()
        val full = if (savedFull > 0) savedFull else REF_FULL_HZ
        val startKg = prefs.getFloat("startKg", FULL_KG.toFloat()).toDouble()
        return pitch / full * c.ratioFromKg(startKg)
    }

    // ================= The three moments =================

    private fun onNewCylinder(pitch: Double, taps: Int) {
        val ratioToNormal = pitch / REF_FULL_HZ
        val now = System.currentTimeMillis()
        // Always track this cylinder against ITS OWN sound: cylinders differ (wall thickness,
        // high-tensile steel models, age), so a fixed reference would mislead for weeks.
        prefs.edit()
            .putLong("cylinderStart", now)
            .putString("ratios", "")
            .putFloat("fullPitch", pitch.toFloat())
            .putFloat("startKg", FULL_KG.toFloat())
            .putFloat("lastRatio", 1.0f)
            .putLong("lastPitchTime", now)
            .apply()
        val startFilter = GasFilter.start(FULL_KG, priorRate(), now)
        saveFilter(startFilter)
        planRefillAlert(startFilter)
        addRatioPoint(now, 1.0)
        val fDays = FULL_KG / priorRate()

        if (ratioToNormal > SHORT_FILL_RATIO) {
            // Only a hint: it rings higher than a typical full cylinder. The scale gives the verdict.
            val estKg = curve().kgFromRatio(ratioToNormal)
            showResult(FULL_KG, fDays, pitch, 1.0, taps)
            setStatus(String.format(Locale.US,
                "Check this one: it rings higher than a typical full cylinder (sounds like about %.1f kg). " +
                    "Ask the delivery person to weigh it, then enter it in Weigh check.", estKg))
            logHistory("new_cylinder", null, null, pitch, ratioToNormal, "rings high - weigh to confirm")
            buzz(BUZZ_WARN)
            speak(
                "This cylinder sounds lighter than usual. Please ask for it to be weighed.",
                "यह सिलेंडर सामान्य से हल्का लगता है। कृपया इसे तौल कर लें।"
            )
        } else {
            showResult(FULL_KG, fDays, pitch, 1.0, taps)
            addFullPitch(pitch)
            setStatus("New cylinder saved. Its full sound is now the reference for this cylinder.")
            logHistory("new_cylinder", FULL_KG, fDays, pitch, 1.0, "sounds full")
            speak("New cylinder looks full. Saved.", "नया सिलेंडर भरा हुआ लगता है। सेव हो गया।")
        }
        showHistory()
    }

    /**
     * Check gas: the sound gives one estimate, the family's usage gives another.
     * The Kalman filter blends them, trusting whichever is more reliable right now.
     */
    private fun onCheckGas(pitch: Double, taps: Int) {
        val c = curve()
        val hasCylinder = prefs.getFloat("fullPitch", 0f) > 0f
        val ratio = measuredRatio(pitch, c)
        val soundKg = c.kgFromRatio(ratio)
        val soundSigma = c.soundSigmaKg(ratio)
        val now = System.currentTimeMillis()

        val f = loadFilter() ?: GasFilter.start(soundKg, priorRate(), now).also { it.p00 = soundSigma * soundSigma }
        f.predict(now)
        val usageKg = f.kg
        // If sound and usage disagree far beyond their uncertainty (3 sigma), something changed
        // (another cylinder, a leak, a big cooking day): trust the sound and restart from it.
        val gate = 3.0 * sqrt(max(f.p00, 0.0) + soundSigma * soundSigma)
        val mismatch = abs(soundKg - usageKg) > gate
        if (mismatch) {
            f.kg = soundKg
            f.p00 = soundSigma * soundSigma
            f.p01 = 0.0
        } else {
            f.update(soundKg, soundSigma)
        }
        saveFilter(f)

        prefs.edit().putFloat("lastRatio", ratio.toFloat()).putLong("lastPitchTime", now).apply()
        addRatioPoint(now, ratio)

        val kg = f.kg
        val days = f.daysLeft()
        showResult(kg, days, pitch, ratio, taps, f.sigmaKg, soundKg, usageKg)
        logHistory("check", kg, days, pitch, ratio,
            String.format(Locale.US, "sound %.1f kg; usage %.1f kg; %s +-%.1f", soundKg, usageKg,
                if (mismatch) "sound trusted (mismatch)" else "blended", f.sigmaKg))

        setStatus(
            if (!hasCylinder) "Tip: press 'New cylinder arrived' when a new one comes. Then the app learns this cylinder."
            else if (mismatch) "The sound doesn't match your usage so far, so I trusted the sound. " +
                "Different cylinder? Press 'New cylinder arrived' when a new one comes."
            else "Done. Sound and your usage pattern were blended."
        )
        val k = kg.roundToInt()
        val d = days.roundToInt()
        speak("About $k kilos of gas left. About $d days to go.", "लगभग $k किलो गैस बची है। लगभग $d दिन चलेगी।")
        if (planRefillAlert(f)) {
            buzz(BUZZ_WARN)
            speak("Gas is running low. Book your refill now.", "गैस कम है। अभी रिफिल बुक करें।")
            setStatus("Gas could run out within 3 days. Press 'Book refill'.")
        }
        showHistory()
    }

    /**
     * Uses the PESSIMISTIC days left (kg minus its uncertainty), because a refill takes days to arrive.
     * Low now -> notify now (returns true). Otherwise -> schedule a notification for the day it gets low.
     */
    private fun planRefillAlert(f: GasFilter): Boolean {
        val rate = max(f.rate, 0.05)
        val pessDays = max(0.0, (f.kg - f.sigmaKg) / rate)
        return if (pessDays <= ALERT_DAYS) {
            RefillAlert.show(this, String.format(Locale.US,
                "About %d days of gas left, maybe only %d. Book now so the refill arrives in time.",
                f.daysLeft().roundToInt(), pessDays.roundToInt()))
            true
        } else {
            val at = System.currentTimeMillis() + ((pessDays - ALERT_DAYS) * DAY_MS).toLong()
            RefillAlert.schedule(this, at, "Your gas may run out in about 3 days. Book your refill now.")
            false
        }
    }

    /**
     * Self-calibration: when the flame goes out, the cylinder is truly empty (0 kg).
     * From full (14.2 kg) to empty, every check in between teaches this home's own
     * sound curve, and the cylinder's lifetime teaches the family's real usage. No scale needed.
     */
    private fun onGasFinished(pitch: Double, taps: Int) {
        if (prefs.getFloat("fullPitch", 0f) <= 0f) {
            setStatus("This cylinder's full sound was never saved, so I can't learn from it. Next time press 'New cylinder arrived' when it comes.")
            return
        }
        val c = curve()
        val ratio = measuredRatio(pitch, c)
        val now = System.currentTimeMillis()
        val start = prefs.getLong("cylinderStart", now)
        val lasted = (now - start) / DAY_MS
        val startKg = prefs.getFloat("startKg", FULL_KG.toFloat()).toDouble()
        val points = loadRatioPoints().map { Pair((it.first - start) / DAY_MS, it.second) }

        val learned = c.learnCylinder(points, lasted, ratio, startKg)
        saveCurve(learned)
        appendCalib(ratio, 0.0)
        var note = String.format(Locale.US, "Learned this home's empty sound (ratio %.3f) from %d readings.", ratio, points.size)

        if (lasted in 5.0..120.0) {
            val r = startKg / lasted
            val old = prefs.getFloat("learnedRate", 0f).toDouble()
            val newRate = if (old > 0.05) (old + r) / 2.0 else r
            prefs.edit().putFloat("learnedRate", newRate.toFloat()).apply()
            usualDaysEdit.setText(lasted.roundToInt().toString())
            saveSettings()
            note += String.format(Locale.US, " This cylinder lasted %d days (%.2f kg a day).", lasted.roundToInt(), r)
        }
        RefillAlert.cancel(this)
        prefs.edit().remove("kf").putFloat("lastRatio", ratio.toFloat()).putLong("lastPitchTime", now).apply()
        showResult(0.0, 0.0, pitch, ratio, taps)
        logHistory("gas_finished", 0.0, 0.0, pitch, ratio, "learned curve + usage")
        setStatus("$note Now press 'New cylinder arrived' for the new one.")
        speak(
            "Thank you. I learned from this cylinder. Book your refill now.",
            "धन्यवाद। मैंने इस सिलेंडर से सीख लिया। अब रिफिल बुक करें।"
        )
        showHistory()
    }

    // ================= Weigh check (real kg -> learn) =================

    private fun weighCheck() {
        saveSettings()
        val scale = scaleEdit.text.toString().trim().replace(',', '.').toDoubleOrNull()
        val tw = twEdit.text.toString().trim().replace(',', '.').toDoubleOrNull()
        if (scale == null || tw == null) {
            Toast.makeText(this, "Type the scale reading and the TW number (on the cylinder collar).", Toast.LENGTH_LONG).show()
            return
        }
        val gasKg = scale - tw
        if (gasKg < -0.5 || gasKg > 16.0) {
            setStatus(String.format(Locale.US, "Scale %.1f - TW %.1f = %.1f kg. That doesn't look right, please check both numbers.", scale, tw, gasKg))
            return
        }
        val kg = gasKg.coerceIn(0.0, FULL_KG)
        val now = System.currentTimeMillis()
        var note = String.format(Locale.US, "Weighed: %.2f kg of gas inside.", gasKg)

        val start = prefs.getLong("cylinderStart", 0L)
        val fresh = start > 0 && now - start < 86_400_000L

        // Learn the curve from a real weight, if we tapped this cylinder in the last 30 minutes.
        val lastRatio = prefs.getFloat("lastRatio", 0f).toDouble()
        val lastTime = prefs.getLong("lastPitchTime", 0L)
        if (!fresh && lastRatio > 1.0 && now - lastTime < 30 * 60 * 1000L) {
            saveCurve(curve().learnPoint(kg / FULL_KG, lastRatio))
            appendCalib(lastRatio, gasKg)
            note += " Learned from your last tap."
        }

        val f: GasFilter
        if (fresh) {
            // The saved "full" sound was really at this weight: remember it, restart the filter.
            prefs.edit().putFloat("startKg", kg.toFloat()).apply()
            f = GasFilter.start(kg, priorRate(), now)
        } else {
            f = loadFilter() ?: GasFilter.start(kg, priorRate(), now)
            f.predict(now)
            f.update(kg, 0.1)                         // a scale is very reliable
        }
        saveFilter(f)
        planRefillAlert(f)

        if (fresh && gasKg < SHORT_FILL_KG) {
            note += String.format(Locale.US, " SHORT by %.2f kg compared to 14.2 kg!", FULL_KG - gasKg)
            buzz(BUZZ_WARN)
            speak(
                String.format(Locale.US, "This cylinder is short by %.1f kilos.", FULL_KG - gasKg),
                String.format(Locale.US, "यह सिलेंडर %.1f किलो कम है।", FULL_KG - gasKg)
            )
            logHistory("weigh", gasKg, f.daysLeft(), null, null, "SHORT FILL BY WEIGHT")
        } else {
            logHistory("weigh", gasKg, f.daysLeft(), null, null, "")
            speak(
                String.format(Locale.US, "%.1f kilos of gas inside.", gasKg),
                String.format(Locale.US, "अंदर %.1f किलो गैस है।", gasKg)
            )
        }
        showResult(f.kg, f.daysLeft(), null, null, 0, f.sigmaKg)
        setStatus(note)
        showHistory()
    }

    // ================= Delivery check (new cylinder at the door) =================

    /** Full-cylinder pitches from this home's past cylinders (newest last, at most 10). */
    private fun fullPitches(): List<Double> {
        val saved = (prefs.getString("fullPitches", "") ?: "")
            .split(";").mapNotNull { it.toDoubleOrNull() }.filter { it > 0 }
        if (saved.isNotEmpty()) return saved
        val current = prefs.getFloat("fullPitch", 0f).toDouble()
        return if (current > 0) listOf(current) else emptyList()
    }

    private fun addFullPitch(pitch: Double) {
        val list = (fullPitches() + pitch).takeLast(10)
        prefs.edit().putString("fullPitches", list.joinToString(";") { String.format(Locale.US, "%.2f", it) }).apply()
    }

    /** Step 1: the sound. Compared with the median full pitch of this home's past cylinders. */
    private fun onDeliverySound(pitch: Double) {
        val refs = fullPitches()
        val sound = if (refs.isEmpty()) {
            DeliverySound(pitch, null, light = false, first = true)
        } else {
            val ratio = pitch / median(refs)
            // Same hint threshold as "New cylinder": rings more than 3% higher than usual.
            DeliverySound(pitch, ratio, light = ratio > SHORT_FILL_RATIO, first = false)
        }
        delivery = sound
        setStatus(
            if (sound.light) "It sounds lighter than usual. Next: the safety date on the collar."
            else "Sound checked. Next: the safety date on the collar."
        )
        // Step 2: the safety date on the collar
        AlertDialog.Builder(this)
            .setTitle("Now check the safety date")
            .setMessage("Take a photo of the code painted on the collar (like A-27). It shows when the cylinder's safety test is due.")
            .setPositiveButton("Scan collar") { _, _ -> startSafetyScan() }
            .setNegativeButton("Skip") { _, _ -> finishDelivery(null, null) }
            .setOnCancelListener { finishDelivery(null, null) }
            .show()
        speak("Now take a photo of the code on the collar.", "अब कॉलर पर लिखे कोड की फ़ोटो लें।")
    }

    /** Step 3: one clear result, spoken, saved to history, shareable. */
    private fun finishDelivery(letter: Char?, yy: Int?) {
        val sound = delivery ?: return
        delivery = null
        val safety = if (letter != null && yy != null) safetyStatus(letter, yy) else null
        val code = if (letter != null && yy != null) "$letter-${String.format(Locale.US, "%02d", yy)}" else null
        val overdue = safety?.first == "OVERDUE"

        if (!sound.light) addFullPitch(sound.pitch)   // a full-sounding cylinder becomes a reference too

        val headline = when {
            sound.light || overdue -> "Check this cylinder"
            sound.first -> "First delivery saved"
            safety == null -> "Sounds full"
            else -> "Sounds full, test date OK"
        }
        val en = StringBuilder()
        val hi = StringBuilder()
        when {
            sound.first -> {
                en.append("First delivery: I'll learn this cylinder as full. No sound warning this time. ")
                hi.append("पहली डिलीवरी: मैं इस सिलेंडर को भरा हुआ मानकर याद रखूँगा। इस बार आवाज़ की चेतावनी नहीं। ")
            }
            sound.light -> {
                en.append("Sounds lighter than usual. Ask the delivery person to weigh it. They carry a scale. " +
                    "You can refuse a cylinder if the gas is off by more than 150 g. ")
                hi.append("यह सिलेंडर सामान्य से हल्का लगता है। डिलीवरी वाले से इसे तौलने को कहें, उनके पास तराज़ू होता है। " +
                    "अगर गैस 150 ग्राम से ज़्यादा कम हो, तो आप सिलेंडर लेने से मना कर सकते हैं। ")
            }
            else -> {
                en.append("Sounds full. ")
                hi.append("सिलेंडर भरा हुआ लगता है। ")
            }
        }
        when (safety?.first) {
            null -> { en.append("Safety date not checked."); hi.append("सुरक्षा तारीख नहीं जांची गई।") }
            "OVERDUE" -> {
                en.append("The safety test date has passed ($code). Ask for a different cylinder.")
                hi.append("सुरक्षा जांच की तारीख निकल चुकी है। दूसरा सिलेंडर माँगें।")
            }
            "DUE SOON" -> {
                en.append("Test date OK, but due soon ($code).")
                hi.append("जांच की तारीख ठीक है, पर जल्द आने वाली है।")
            }
            else -> { en.append("Test date OK ($code)."); hi.append("जांच की तारीख ठीक है।") }
        }
        val soundNote = if (sound.first) "" else
            "\n\nThe sound is only a hint: it compares this cylinder with your past full ones. The scale decides."

        val note = when {
            sound.first -> "first delivery - learned as full"
            sound.light -> "sounds lighter - ask to weigh"
            else -> "sounds full"
        } + (if (code != null) "; test due $code ${safety?.first}" else "; date not checked")
        logHistory("delivery", null, null, sound.pitch, sound.ratio, note)
        showHistory()
        setStatus("Delivery check: $en")

        if (sound.light || overdue) buzz(BUZZ_WARN) else buzz(BUZZ_DONE)
        speak(en.toString(), hi.toString())

        val shareText = "PooraGas delivery check (" +
            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date()) + ")\n" +
            headline + "\n" + en.toString().trim() +
            "\n\nSound check is an estimate made offline on the phone, compared with this home's past full cylinders."
        AlertDialog.Builder(this)
            .setTitle(headline)
            .setMessage(en.toString().trim() + soundNote)
            .setPositiveButton("OK", null)
            .setNeutralButton("Share") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "PooraGas delivery check")
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                startActivity(Intent.createChooser(send, "Share delivery check"))
            }
            .show()
    }

    // ================= Camera safety scan =================

    private fun startSafetyScan() {
        try {
            val dir = File(cacheDir, "photos").apply { mkdirs() }
            val file = File(dir, "collar.jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            photoUri = uri
            setStatus("Take a clear photo of the cylinder collar where the code (like A-27) is painted.")
            takePhoto.launch(uri)
        } catch (e: Exception) {
            setStatus("Camera error: ${e.message}. You can type the code instead.")
            askCodeManually()
        }
    }

    private fun readSafetyCode(uri: Uri) {
        setStatus("Reading the code (on the phone, offline)...")
        try {
            val image = InputImage.fromFilePath(this, uri)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(image)
                .addOnSuccessListener { result ->
                    val text = result.text
                    // During a delivery check the photo is of the NEW cylinder: keep the current TW.
                    if (delivery == null) findTareWeight(text)?.let {
                        twEdit.setText(String.format(Locale.US, "%.1f", it))
                        prefs.edit().putString("tw", twEdit.text.toString()).apply()
                    }
                    val code = findTestDue(text, Calendar.getInstance().get(Calendar.YEAR) % 100)
                    if (code != null) saveSafety(code.first, code.second)
                    else {
                        setStatus("Couldn't read the code. Type it yourself (for example A-27).")
                        askCodeManually()
                    }
                }
                .addOnFailureListener {
                    setStatus("Couldn't read the photo. Type the code yourself.")
                    askCodeManually()
                }
        } catch (e: Exception) {
            setStatus("Couldn't open the photo: ${e.message}")
            askCodeManually()
        }
    }

    private fun askCodeManually() {
        val input = EditText(this)
        input.hint = "A-27"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        AlertDialog.Builder(this)
            .setTitle("Test due code on the collar")
            .setView(input)
            .setPositiveButton("Check") { _, _ ->
                val code = findTestDue(input.text.toString(), Calendar.getInstance().get(Calendar.YEAR) % 100, anyYear = true)
                if (code != null) saveSafety(code.first, code.second)
                else {
                    setStatus("Please type it like A-27 (letter A/B/C/D, then 2 digits).")
                    if (delivery != null) finishDelivery(null, null)
                }
            }
            .setNegativeButton("Cancel") { _, _ -> if (delivery != null) finishDelivery(null, null) }
            .setOnCancelListener { if (delivery != null) finishDelivery(null, null) }
            .show()
    }

    private fun saveSafety(letter: Char, yy: Int) {
        if (delivery != null) {
            finishDelivery(letter, yy)
            return
        }
        prefs.edit().putString("testDue", "$letter-${String.format(Locale.US, "%02d", yy)}").apply()
        setStatus("Read the code as $letter-${String.format(Locale.US, "%02d", yy)}. Please check it matches the paint on the collar.")
        logHistory("safety", null, null, null, null, "test due $letter-$yy: ${safetyStatus(letter, yy).first}")
        showSafety(speakIt = true)
        showHistory()
    }

    /** Returns (status word, explanation). Quarter letter: A=Jan-Mar, B=Apr-Jun, C=Jul-Sep, D=Oct-Dec. */
    private fun safetyStatus(letter: Char, yy: Int): Pair<String, String> {
        val endMonth = when (letter) { 'A' -> 3; 'B' -> 6; 'C' -> 9; else -> 12 }
        val months = arrayOf("", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val now = Calendar.getInstance()
        val nowIndex = now.get(Calendar.YEAR) * 12 + now.get(Calendar.MONTH) + 1
        val dueIndex = (2000 + yy) * 12 + endMonth
        val when_ = "${months[endMonth]} ${2000 + yy}"
        return when {
            nowIndex > dueIndex -> Pair("OVERDUE", "Safety test was due by $when_. Ask the agency to replace this cylinder.")
            dueIndex - nowIndex <= 3 -> Pair("DUE SOON", "Safety test due by $when_.")
            else -> Pair("OK", "Safety test due by $when_. This cylinder is fine.")
        }
    }

    private fun showSafety(speakIt: Boolean = false) {
        val code = prefs.getString("testDue", "") ?: ""
        if (code.length < 4) {
            safetyText.text = "Safety code: not scanned yet."
            return
        }
        val letter = code[0]
        val yy = code.substring(2).toIntOrNull() ?: return
        val (word, msg) = safetyStatus(letter, yy)
        safetyText.text = "Safety code $code: $word. $msg"
        if (speakIt) {
            when (word) {
                "OVERDUE" -> {
                    buzz(BUZZ_WARN)
                    speak("Warning. This cylinder's safety test date has passed. Ask the gas agency to replace it.",
                        "सावधान। इस सिलेंडर की सुरक्षा जांच की तारीख निकल चुकी है। गैस एजेंसी से इसे बदलवाएं।")
                }
                "DUE SOON" -> speak("This cylinder's safety test is due soon.", "इस सिलेंडर की सुरक्षा जांच जल्द होनी है।")
                else -> speak("Safety date is fine.", "सुरक्षा तारीख ठीक है।")
            }
        }
    }

    // ================= History + report =================

    private fun historyFile() = File(getExternalFilesDir(null), "history.csv")

    private fun logHistory(type: String, kg: Double?, days: Double?, pitch: Double?, ratio: Double?, note: String) {
        try {
            val f = historyFile()
            if (!f.exists()) f.writeText("time,type,kg,days_left,pitch_hz,ratio,note\n")
            val t = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            fun fmt(v: Double?, p: Int) = if (v == null) "" else String.format(Locale.US, "%.${p}f", v)
            f.appendText("$t,$type,${fmt(kg, 2)},${fmt(days, 1)},${fmt(pitch, 2)},${fmt(ratio, 4)},${note.replace(",", ";")}\n")
        } catch (_: Exception) {
        }
    }

    private fun appendCalib(ratio: Double, kg: Double) {
        try {
            val f = File(getExternalFilesDir(null), "calibration.csv")
            if (!f.exists()) f.writeText("time_ms,ratio,real_kg\n")
            f.appendText(String.format(Locale.US, "%d,%.4f,%.2f\n", System.currentTimeMillis(), ratio, kg))
        } catch (_: Exception) {
        }
    }

    private fun readHistory(): List<String> = try {
        val f = historyFile()
        if (f.exists()) f.readLines().drop(1).filter { it.isNotBlank() } else emptyList()
    } catch (_: Exception) { emptyList() }

    private fun showHistory() {
        val lines = readHistory().takeLast(5).reversed()
        historyText.text = if (lines.isEmpty()) "No checks yet." else lines.joinToString("\n") { line ->
            val p = line.split(",")
            val kg = p.getOrNull(2).orEmpty()
            val note = p.getOrNull(6).orEmpty()
            "${p.getOrNull(0)}  ${p.getOrNull(1)}  ${if (kg.isNotEmpty()) "$kg kg" else ""}  $note".trim()
        }
    }

    private fun shareReport() {
        val sb = StringBuilder()
        sb.append("PooraGas report\n")
        val code = prefs.getString("testDue", "") ?: ""
        if (code.length >= 4) {
            val yy = code.substring(2).toIntOrNull()
            if (yy != null) sb.append("Cylinder safety code $code: ${safetyStatus(code[0], yy).second}\n")
        }
        sb.append("\nRecent checks (time, type, kg, days left, note):\n")
        readHistory().takeLast(15).forEach { line ->
            val p = line.split(",")
            sb.append("${p.getOrNull(0)}  ${p.getOrNull(1)}  ${p.getOrNull(2)} kg  ${p.getOrNull(3)}  ${p.getOrNull(6)}\n")
        }
        sb.append("\nTap readings are estimates from the cylinder's sound, measured offline on the phone. ")
        sb.append("Weigh readings are scale minus the TW printed on the cylinder.")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "PooraGas cylinder report")
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(send, "Share report"))
    }

    // ================= Screen =================

    private fun showResult(
        kg: Double, days: Double?, pitch: Double?, ratio: Double?, taps: Int,
        sigma: Double? = null, soundKg: Double? = null, usageKg: Double? = null
    ) {
        // When the blended estimate is still unsure and low, show a band, not a fake exact number.
        val unsureLow = sigma != null && sigma > 1.5 && kg < 3.0
        kgText.text = when {
            unsureLow -> "Under 3 kg"
            sigma != null -> String.format(Locale.US, "%.1f kg \u00B1%.1f", kg, sigma)
            else -> String.format(Locale.US, "%.1f kg", kg)
        }
        gauge.progress = ((kg / FULL_KG) * 100).roundToInt().coerceIn(0, 100)
        daysText.text = if (days != null) String.format(Locale.US, "About %d days left", days.roundToInt()) else ""
        val learnedN = curve().learned
        val lines = ArrayList<String>()
        if (pitch != null && ratio != null)
            lines.add(String.format(Locale.US, "Pitch %.1f Hz | ratio %.3f | %d taps agreed", pitch, ratio, taps))
        else lines.add("From the scale")
        if (soundKg != null && usageKg != null)
            lines.add(String.format(Locale.US, "Sound says %.1f kg | your usage predicts %.1f kg | blended", soundKg, usageKg))
        lines.add(if (learnedN > 0) "Learned from $learnedN of your cylinders/weighings | offline"
                  else "Using published curve; learns from your cylinders | offline")
        detailText.text = lines.joinToString("\n")
        prefs.edit().putFloat("lastKg", kg.toFloat()).putFloat("lastDays", (days ?: -1.0).toFloat()).apply()
    }

    private fun showLastResult() {
        val kg = prefs.getFloat("lastKg", -1f)
        if (kg >= 0f) {
            kgText.text = String.format(Locale.US, "%.1f kg", kg)
            gauge.progress = ((kg / FULL_KG) * 100).roundToInt().coerceIn(0, 100)
            val d = prefs.getFloat("lastDays", -1f)
            daysText.text = if (d >= 0f) String.format(Locale.US, "About %d days left", d.roundToInt()) else ""
            detailText.text = "Last check. Press 'Check gas' for a new one."
        }
    }

    private fun setButtons(enabled: Boolean) {
        listOf(checkBtn, newBtn, finishBtn, scanBtn, weighBtn, bookBtn, shareBtn, dataBtn, deliveryBtn).forEach { it.isEnabled = enabled }
    }

    private fun setStatus(s: String) {
        statusText.text = s
    }

    private fun saveSettings() {
        prefs.edit()
            .putString("usualDays", usualDaysEdit.text.toString().trim())
            .putString("bookingNumber", bookingEdit.text.toString().trim())
            .putString("tw", twEdit.text.toString().trim())
            .apply()
    }

    private fun bookRefill() {
        saveSettings()
        val number = bookingEdit.text.toString().trim()
        if (number.isEmpty()) {
            Toast.makeText(this, "Type your gas booking number in the box below first.", Toast.LENGTH_LONG).show()
            return
        }
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
    }

    // ================= Hearing taps =================

    private class TapStats {
        val pitches = ArrayList<Double>()
        var moved = 0
        var bad = 0
    }

    /** Listens until n good taps (or timeout). Rejects clanks, noise and taps while the phone moved. */
    @SuppressLint("MissingPermission")
    private fun collectTaps(n: Int, onProgress: (Int, String) -> Unit): TapStats {
        val stats = TapStats()
        val rec = openRecorder()
        val chunk = 1024
        val buf = ShortArray(chunk)
        val preSamples = SAMPLE_RATE * TAP_PRE_MS / 1000
        val postSamples = SAMPLE_RATE * TAP_POST_MS / 1000
        val pre = ShortArray(preSamples)
        var background = 300.0
        var warmup = SAMPLE_RATE / 2
        var heard = 0L
        val maxSamples = SAMPLE_RATE.toLong() * TIMEOUT_S
        var warnedNoisy = false

        rec.startRecording()
        try {
            while (measuring && stats.pitches.size < n && heard < maxSamples) {
                val got = rec.read(buf, 0, chunk)
                if (got <= 0) continue
                heard += got

                var maxAbs = 0
                var sumSq = 0.0
                for (i in 0 until got) {
                    val v = abs(buf[i].toInt())
                    if (v > maxAbs) maxAbs = v
                    sumSq += v.toDouble() * v
                }
                val rms = sqrt(sumSq / got)

                if (warmup > 0) {
                    warmup -= got
                    background = 0.8 * background + 0.2 * rms
                    keepRecent(pre, buf, got)
                    continue
                }
                if (!warnedNoisy && background > NOISY_RMS) {
                    warnedNoisy = true
                    onProgress(stats.pitches.size, "It's noisy here. Tap a little harder, or wait for the noise to stop.")
                }

                val threshold = max(TRIGGER_MIN.toDouble(), background * TRIGGER_RATIO)
                if (maxAbs > threshold) {
                    val total = preSamples + postSamples
                    val cap = ShortArray(total)
                    System.arraycopy(pre, 0, cap, 0, preSamples)
                    var filled = preSamples
                    val first = min(got, total - filled)
                    System.arraycopy(buf, 0, cap, filled, first)
                    filled += first
                    while (filled < total && measuring) {
                        val r = rec.read(cap, filled, total - filled)
                        if (r <= 0) break
                        filled += r
                    }
                    if (filled < total) break

                    val result = TapAnalyzer.analyze(cap, preSamples, SAMPLE_RATE, 65536, 500.0, 1200.0, 300.0, 3000.0)
                    val p = trackedPitch(result)
                    val moved = System.currentTimeMillis() - lastMoveMs < 600
                    when {
                        moved -> {
                            stats.moved++
                            onProgress(stats.pitches.size, "Phone moved - that tap was skipped. Keep the phone still.")
                        }
                        p < 500.0 || p > 1200.0 || result.decayMs.toDouble() < MIN_DECAY_MS -> {
                            stats.bad++
                            onProgress(stats.pitches.size, "That didn't sound like a cylinder tap - skipped.")
                        }
                        else -> {
                            stats.pitches.add(p)
                            buzz(BUZZ_TICK)
                            onProgress(stats.pitches.size, "")
                        }
                    }

                    val discard = SAMPLE_RATE * COOLDOWN_MS / 1000
                    var d = 0
                    while (d < discard && measuring) {
                        val r = rec.read(buf, 0, chunk)
                        if (r <= 0) break
                        d += r
                    }
                    pre.fill(0.toShort())
                } else {
                    background = 0.95 * background + 0.05 * rms
                    keepRecent(pre, buf, got)
                }
            }
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
        return stats
    }

    /** Follow the same tone every time: the lowest strong tone between 500 and 1200 Hz. */
    private fun trackedPitch(r: TapAnalyzer.Result): Double {
        val inRange = listOf(r.peak1, r.peak2, r.peak3).filter { it in 500.0..1200.0 }
        return inRange.minOrNull() ?: r.peak1
    }

    /** Keep only taps within AGREE_PCT of the median. */
    private fun keepAgreeing(values: List<Double>): List<Double> {
        if (values.isEmpty()) return values
        val m = median(values)
        return values.filter { abs(it - m) / m * 100.0 <= AGREE_PCT }
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }

    private fun keepRecent(pre: ShortArray, buf: ShortArray, n: Int) {
        val p = pre.size
        if (n >= p) {
            System.arraycopy(buf, n - p, pre, 0, p)
        } else {
            System.arraycopy(pre, n, pre, 0, p - n)
            System.arraycopy(buf, 0, pre, p - n, n)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord {
        val bufBytes = max(
            AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
            SAMPLE_RATE * 2 * 2
        )
        val sources = listOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (src in sources) {
            try {
                val rec = AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes)
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Could not open the microphone.")
    }
}

// ================= Text parsing (pure Kotlin, tested separately) =================

/** Finds a test-due code like "A-27", "B 26", "C.25". Returns (letter, 2-digit year). */
fun findTestDue(text: String, nowYY: Int, anyYear: Boolean = false): Pair<Char, Int>? {
    val re = Regex("""(?<![A-Z0-9])([ABCD])\s?[-–._/]?\s?(\d{2})(?!\d)""")
    val all = re.findAll(text.uppercase()).map { Pair(it.groupValues[1][0], it.groupValues[2].toInt()) }.toList()
    // Codes are at most about 5 years ahead (test every 5 years) or a few years overdue.
    val plausible = all.filter { anyYear || (it.second >= nowYY - 6 && it.second <= nowYY + 6) }
    return plausible.firstOrNull()
}

/** Finds the tare weight after "TW", for example "TW 15.4" or "T.W.-15,6". */
fun findTareWeight(text: String): Double? {
    val re = Regex("""T\s?\.?\s?W\s?\.?\s?[:\-=]?\s?(\d{1,2}(?:[.,]\d{1,2})?)""")
    return re.findAll(text.uppercase())
        .mapNotNull { it.groupValues[1].replace(',', '.').toDoubleOrNull() }
        .firstOrNull { it in 10.0..25.0 }
}
