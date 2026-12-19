package com.pooragas.datacollector

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * PooraGas - Data collector (spoon tap + ring pitch).
 *
 * TAP mode (default): press "Start listening", then tap the cylinder with a spoon.
 *   Each tap is detected automatically, 1.5 s is recorded, the ring pitch is
 *   measured and shown big on screen, and the tap is saved. Keep tapping.
 * SWEEP mode (optional): each press plays a 0.5 s sweep and records the ring-out.
 *
 * Saved in: /Android/data/com.pooragas.datacollector/files/
 *   one .wav per tap + taps.csv
 * Pull to laptop:
 *   adb pull /sdcard/Android/data/com.pooragas.datacollector/files ./data
 */
class MainActivity : AppCompatActivity() {

    // ---------- Settings you can change ----------
    private val SAMPLE_RATE = 48000
    private val TAP_POST_MS = 1500        // record this long after a tap
    private val TAP_PRE_MS = 20           // keep this much audio from just before the tap
    private val MAIN_MIN_HZ = 500.0       // search range for the main ring pitch
    private val MAIN_MAX_HZ = 1200.0
    private val SIDE_MIN_HZ = 300.0       // search range for the 2nd and 3rd peaks
    private val SIDE_MAX_HZ = 3000.0
    private val FFT_SIZE = 65536          // ~0.73 Hz per bin at 48 kHz
    private val TRIGGER_MIN = 2500        // a tap must be at least this loud (max 32767)
    private val TRIGGER_RATIO = 8.0       // ...and this many times louder than background
    private val COOLDOWN_MS = 400         // ignore audio this long after each saved tap
    private val SWEEP_PRE_MS = 250        // sweep mode timing
    private val SWEEP_MS = 500
    private val SWEEP_POST_MS = 750
    private val F0 = 200.0                // sweep start Hz
    private val F1 = 8000.0               // sweep end Hz
    // ----------------------------------------------

    private val PERM_CODE = 101
    private val CSV_NAME = "taps.csv"
    private val CSV_HEADER =
        "timestamp_ms,filename,container,mode,fill_level,height_cm," +
            "peak1_hz,peak2_hz,peak3_hz,decay_ms,audio_source,sample_rate"

    private lateinit var containerEdit: EditText
    private lateinit var fillEdit: EditText
    private lateinit var heightEdit: EditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var peakText: TextView
    private lateinit var statusText: TextView
    private lateinit var startBtn: Button
    private lateinit var undoBtn: Button

    // Copies of the text fields that the background thread can read safely.
    @Volatile private var curContainer = ""
    @Volatile private var curFill = ""
    @Volatile private var curHeight = ""

    @Volatile private var listening = false
    @Volatile private var busy = false
    private var listenThread: Thread? = null

    private val fileLock = Any()
    private val savedFiles = ArrayList<String>()   // for Undo

    private val saveDir: File by lazy { getExternalFilesDir(null) ?: filesDir }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        containerEdit = findViewById(R.id.containerEdit)
        fillEdit = findViewById(R.id.fillEdit)
        heightEdit = findViewById(R.id.heightEdit)
        modeGroup = findViewById(R.id.modeGroup)
        peakText = findViewById(R.id.peakText)
        statusText = findViewById(R.id.statusText)
        startBtn = findViewById(R.id.startBtn)
        undoBtn = findViewById(R.id.undoBtn)

        watch(containerEdit) { curContainer = it }
        watch(fillEdit) { curFill = it }
        watch(heightEdit) { curHeight = it }

        modeGroup.setOnCheckedChangeListener { _, _ ->
            stopListening()
            startBtn.text = buttonLabel()
        }
        startBtn.text = buttonLabel()

        startBtn.setOnClickListener {
            if (!hasMicPermission()) {
                ActivityCompat.requestPermissions(
                    this, arrayOf(Manifest.permission.RECORD_AUDIO), PERM_CODE
                )
                return@setOnClickListener
            }
            if (isTapMode()) {
                if (listening) stopListening() else startListening()
            } else {
                recordSweepOnce()
            }
        }

        undoBtn.setOnClickListener { undoLast() }
    }

    override fun onPause() {
        super.onPause()
        stopListening()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERM_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                setStatus("Microphone allowed. Press the button again to start.")
            } else {
                setStatus("Microphone permission is needed.")
            }
        }
    }

    // ---------------- UI helpers ----------------

    private fun isTapMode() = modeGroup.checkedRadioButtonId != R.id.radioSweep

    private fun buttonLabel(): String =
        if (isTapMode()) {
            if (listening) "Stop listening" else "Start listening"
        } else {
            "Record sweep"
        }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun watch(e: EditText, set: (String) -> Unit) {
        set(e.text.toString().trim())
        e.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                set(s?.toString()?.trim() ?: "")
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }

    private fun setStatus(s: String) {
        statusText.text = s
    }

    /** Keep file names and CSV cells clean: letters, digits, dot, dash, underscore only. */
    private fun safe(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

    // ---------------- Tap mode ----------------

    private fun startListening() {
        if (listening) return
        listening = true
        startBtn.text = buttonLabel()
        setStatus("Starting microphone...")
        listenThread = thread {
            try {
                listenLoop()
            } catch (e: Exception) {
                runOnUiThread { setStatus("Error: ${e.message}") }
            } finally {
                listening = false
                runOnUiThread { startBtn.text = buttonLabel() }
            }
        }
    }

    private fun stopListening() {
        listening = false
        if (::startBtn.isInitialized) startBtn.text = buttonLabel()
    }

    private fun listenLoop() {
        val (rec, source) = openRecorder()
        val chunk = 1024
        val buf = ShortArray(chunk)
        val preSamples = SAMPLE_RATE * TAP_PRE_MS / 1000
        val postSamples = SAMPLE_RATE * TAP_POST_MS / 1000
        val pre = ShortArray(preSamples)   // rolling copy of the most recent audio
        var background = 300.0             // running estimate of background loudness (RMS)
        var warmup = SAMPLE_RATE / 2       // first 0.5 s: only learn the background

        rec.startRecording()
        runOnUiThread {
            setStatus("Listening. Tap the cylinder once with a spoon, wait for the result, then tap again.\nMic: $source")
        }

        try {
            while (listening) {
                val n = rec.read(buf, 0, chunk)
                if (n <= 0) continue

                var maxAbs = 0
                var sumSq = 0.0
                for (i in 0 until n) {
                    val v = abs(buf[i].toInt())
                    if (v > maxAbs) maxAbs = v
                    sumSq += v.toDouble() * v
                }
                val rms = sqrt(sumSq / n)

                if (warmup > 0) {
                    warmup -= n
                    background = 0.8 * background + 0.2 * rms
                    keepRecent(pre, buf, n)
                    continue
                }

                val threshold = max(TRIGGER_MIN.toDouble(), background * TRIGGER_RATIO)
                if (maxAbs > threshold) {
                    // A tap: copy the audio from just before it, then record 1.5 s more.
                    val total = preSamples + postSamples
                    val cap = ShortArray(total)
                    System.arraycopy(pre, 0, cap, 0, preSamples)
                    var filled = preSamples
                    val first = min(n, total - filled)
                    System.arraycopy(buf, 0, cap, filled, first)
                    filled += first
                    while (filled < total && listening) {
                        val r = rec.read(cap, filled, total - filled)
                        if (r <= 0) break
                        filled += r
                    }
                    if (filled < total) break   // stopped in the middle of a tap

                    handleCapture(cap, "tap", source, preSamples)

                    // Cooldown: throw away a little audio so the same ring doesn't trigger again.
                    val discard = SAMPLE_RATE * COOLDOWN_MS / 1000
                    var d = 0
                    while (d < discard && listening) {
                        val r = rec.read(buf, 0, chunk)
                        if (r <= 0) break
                        d += r
                    }
                    pre.fill(0.toShort())
                } else {
                    background = 0.95 * background + 0.05 * rms
                    keepRecent(pre, buf, n)
                }
            }
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
        runOnUiThread { setStatus("Stopped. ${savedFiles.size} taps saved this session.") }
    }

    /** Keep the last pre.size samples of audio in `pre`. */
    private fun keepRecent(pre: ShortArray, buf: ShortArray, n: Int) {
        val p = pre.size
        if (n >= p) {
            System.arraycopy(buf, n - p, pre, 0, p)
        } else {
            System.arraycopy(pre, n, pre, 0, p - n)
            System.arraycopy(buf, 0, pre, p - n, n)
        }
    }

    // ---------------- Sweep mode ----------------

    private fun recordSweepOnce() {
        if (busy) return
        busy = true
        startBtn.isEnabled = false
        setStatus("Recording sweep... keep the phone pressed flat and still.")
        thread {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0
                )
                val (samples, source) = recordSweepProbe()
                val ringStart = SAMPLE_RATE * (SWEEP_PRE_MS + SWEEP_MS) / 1000
                handleCapture(samples, "sweep", source, ringStart)
            } catch (e: Exception) {
                runOnUiThread { setStatus("Error: ${e.message}") }
            } finally {
                busy = false
                runOnUiThread { startBtn.isEnabled = true }
            }
        }
    }

    private fun recordSweepProbe(): Pair<ShortArray, String> {
        val sweep = generateSweep()
        val totalSamples = SAMPLE_RATE * (SWEEP_PRE_MS + SWEEP_MS + SWEEP_POST_MS) / 1000
        val (rec, source) = openRecorder()

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(sweep.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(sweep, 0, sweep.size)
        track.setVolume(AudioTrack.getMaxVolume())

        val data = ShortArray(totalSamples)
        rec.startRecording()
        val player = thread {
            try {
                Thread.sleep(SWEEP_PRE_MS.toLong())
                track.play()
            } catch (_: Exception) {
            }
        }
        var read = 0
        while (read < totalSamples) {
            val r = rec.read(data, read, totalSamples - read)
            if (r <= 0) break
            read += r
        }
        try { rec.stop() } catch (_: Exception) {}
        rec.release()
        player.join()
        try { track.stop() } catch (_: Exception) {}
        track.release()
        return Pair(data, source)
    }

    /** Exponential sweep F0 -> F1 with short fade in/out to avoid clicks. */
    private fun generateSweep(): ShortArray {
        val n = SAMPLE_RATE * SWEEP_MS / 1000
        val out = ShortArray(n)
        val tTotal = SWEEP_MS / 1000.0
        val k = ln(F1 / F0)
        val fade = (0.005 * SAMPLE_RATE).toInt().coerceAtLeast(1)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val phase = 2.0 * PI * F0 * tTotal / k * (exp(k * t / tTotal) - 1.0)
            var amp = 0.9
            if (i < fade) amp *= i.toDouble() / fade
            if (i > n - fade) amp *= (n - i).toDouble() / fade
            out[i] = (sin(phase) * amp * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    // ---------------- Microphone ----------------

    /** Opens the mic: UNPROCESSED first, then VOICE_RECOGNITION, then MIC. */
    @SuppressLint("MissingPermission")
    private fun openRecorder(): Pair<AudioRecord, String> {
        val bufBytes = max(
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ),
            SAMPLE_RATE * 2 * 2   // room for ~2 s of audio
        )
        val tries = listOf(
            MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED",
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
            MediaRecorder.AudioSource.MIC to "MIC"
        )
        for ((src, name) in tries) {
            try {
                val rec = AudioRecord(
                    src, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) return Pair(rec, name)
                rec.release()
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Could not open the microphone.")
    }

    // ---------------- Analyse, save, show ----------------

    private fun handleCapture(samples: ShortArray, mode: String, source: String, analyzeFrom: Int) {
        val r = TapAnalyzer.analyze(
            samples, analyzeFrom, SAMPLE_RATE, FFT_SIZE,
            MAIN_MIN_HZ, MAIN_MAX_HZ, SIDE_MIN_HZ, SIDE_MAX_HZ
        )
        val ts = System.currentTimeMillis()
        val container = safe(curContainer.ifEmpty { "unknown" })
        val fill = safe(curFill.ifEmpty { "na" })
        val height = safe(curHeight.ifEmpty { "na" })
        val name = "${container}_${mode}_f${fill}_h${height}_$ts.wav"

        val count = synchronized(fileLock) {
            writeWav(File(saveDir, name), samples)
            val csv = File(saveDir, CSV_NAME)
            if (!csv.exists()) csv.writeText(CSV_HEADER + "\n")
            csv.appendText(
                String.format(
                    Locale.US,
                    "%d,%s,%s,%s,%s,%s,%.2f,%.2f,%.2f,%.1f,%s,%d\n",
                    ts, name, container, mode, fill, height,
                    r.peak1, r.peak2, r.peak3, r.decayMs, source, SAMPLE_RATE
                )
            )
            savedFiles.add(name)
            savedFiles.size
        }

        runOnUiThread {
            peakText.text = String.format(Locale.US, "%.1f Hz", r.peak1)
            setStatus(
                String.format(
                    Locale.US,
                    "Saved tap #%d (%s)\n2nd peak %.1f Hz, 3rd peak %.1f Hz\nDecay %.0f ms   Mic: %s\n%s",
                    count, mode, r.peak2, r.peak3, r.decayMs, source,
                    if (mode == "tap" && listening) "Listening... tap again." else ""
                )
            )
        }
    }

    private fun undoLast() {
        val removed: String? = synchronized(fileLock) {
            val last = if (savedFiles.isEmpty()) null else savedFiles.removeAt(savedFiles.size - 1)
            if (last != null) {
                File(saveDir, last).delete()
                val csv = File(saveDir, CSV_NAME)
                if (csv.exists()) {
                    val lines = csv.readLines().toMutableList()
                    val idx = lines.indexOfLast { it.contains(",$last,") }
                    if (idx > 0) {
                        lines.removeAt(idx)
                        csv.writeText(lines.joinToString("\n") + "\n")
                    }
                }
            }
            last
        }
        if (removed == null) {
            setStatus("Nothing to undo in this session.")
        } else {
            peakText.text = "-- Hz"
            setStatus("Deleted last tap: $removed\n${savedFiles.size} taps left this session.")
        }
    }

    // ---------------- WAV writer ----------------

    private fun writeWav(file: File, samples: ShortArray) {
        val dataLen = samples.size * 2
        FileOutputStream(file).use { fos ->
            val h = ByteArray(44)
            "RIFF".toByteArray().copyInto(h, 0)
            writeIntLE(h, 4, 36 + dataLen)
            "WAVE".toByteArray().copyInto(h, 8)
            "fmt ".toByteArray().copyInto(h, 12)
            writeIntLE(h, 16, 16)              // PCM header size
            writeShortLE(h, 20, 1)             // format = PCM
            writeShortLE(h, 22, 1)             // mono
            writeIntLE(h, 24, SAMPLE_RATE)
            writeIntLE(h, 28, SAMPLE_RATE * 2) // byte rate
            writeShortLE(h, 32, 2)             // block align
            writeShortLE(h, 34, 16)            // bits per sample
            "data".toByteArray().copyInto(h, 36)
            writeIntLE(h, 40, dataLen)
            fos.write(h)
            val bytes = ByteArray(dataLen)
            for (i in samples.indices) {
                val s = samples[i].toInt()
                bytes[i * 2] = (s and 0xff).toByte()
                bytes[i * 2 + 1] = ((s shr 8) and 0xff).toByte()
            }
            fos.write(bytes)
        }
    }

    private fun writeIntLE(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xff).toByte()
        b[off + 1] = ((v shr 8) and 0xff).toByte()
        b[off + 2] = ((v shr 16) and 0xff).toByte()
        b[off + 3] = ((v shr 24) and 0xff).toByte()
    }

    private fun writeShortLE(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xff).toByte()
        b[off + 1] = ((v shr 8) and 0xff).toByte()
    }
}

/**
 * Pure-Kotlin sound analysis (no Android code), so it can be tested on a laptop.
 *   peak1  = strongest pitch between mainMin and mainMax (Hann window + interpolation)
 *   peak2/3 = next strongest pitches between sideMin and sideMax, at least 25 Hz apart
 *   decayMs = time for the sound to fall 20 dB after its loudest point
 */
object TapAnalyzer {

    data class Result(val peak1: Double, val peak2: Double, val peak3: Double, val decayMs: Double)

    fun analyze(
        samples: ShortArray, start: Int, sampleRate: Int, fftSize: Int,
        mainMin: Double, mainMax: Double, sideMin: Double, sideMax: Double
    ): Result {
        val s0 = start.coerceIn(0, samples.size)
        val len = min(fftSize, samples.size - s0)
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        if (len > 1) {
            for (i in 0 until len) {
                val w = 0.5 - 0.5 * cos(2.0 * PI * i / (len - 1))   // Hann window
                re[i] = samples[s0 + i] * w
            }
        }
        fft(re, im)

        val half = fftSize / 2
        val mag = DoubleArray(half + 1)
        for (k in 0..half) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
        val binHz = sampleRate.toDouble() / fftSize

        // Main peak: strongest bin in the main range.
        val kMin = (mainMin / binHz).toInt().coerceIn(1, half - 1)
        val kMax = (mainMax / binHz).toInt().coerceIn(1, half - 1)
        var best = kMin
        for (k in kMin..kMax) if (mag[k] > mag[best]) best = k
        val peak1 = interp(mag, best, binHz)

        // 2nd and 3rd: strongest local maxima in the side range, 25 Hz apart from each other.
        val sMin = (sideMin / binHz).toInt().coerceIn(1, half - 1)
        val sMax = (sideMax / binHz).toInt().coerceIn(1, half - 1)
        val candidates = ArrayList<Int>()
        for (k in sMin..sMax) {
            if (mag[k] > mag[k - 1] && mag[k] >= mag[k + 1]) candidates.add(k)
        }
        candidates.sortByDescending { mag[it] }
        val chosen = arrayListOf(peak1)
        for (k in candidates) {
            val f = interp(mag, k, binHz)
            if (chosen.all { abs(it - f) >= 25.0 }) chosen.add(f)
            if (chosen.size == 3) break
        }
        val peak2 = if (chosen.size > 1) chosen[1] else 0.0
        val peak3 = if (chosen.size > 2) chosen[2] else 0.0

        return Result(peak1, peak2, peak3, decayMs(samples, s0, sampleRate))
    }

    /** Parabolic interpolation on log magnitude: finds the peak between bins. */
    private fun interp(mag: DoubleArray, k: Int, binHz: Double): Double {
        if (k <= 0 || k >= mag.size - 1) return k * binHz
        val a = ln(mag[k - 1] + 1e-12)
        val b = ln(mag[k] + 1e-12)
        val c = ln(mag[k + 1] + 1e-12)
        val denom = a - 2.0 * b + c
        val d = if (denom == 0.0) 0.0 else (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5)
        return (k + d) * binHz
    }

    /** Time in ms for the 5 ms envelope to fall to 10% (-20 dB) of its peak. */
    fun decayMs(samples: ShortArray, start: Int, sampleRate: Int): Double {
        val n = samples.size - start
        val w = max(1, sampleRate / 200)   // 5 ms
        if (n <= w + 1) return 0.0
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + abs(samples[start + i].toInt())
        val m = n - w
        var peakIdx = 0
        var peakVal = 0.0
        for (i in 0 until m) {
            val e = (prefix[i + w] - prefix[i]) / w
            if (e > peakVal) { peakVal = e; peakIdx = i }
        }
        if (peakVal <= 0.0) return 0.0
        var j = peakIdx
        while (j < m) {
            val e = (prefix[j + w] - prefix[j]) / w
            if (e < 0.1 * peakVal) break
            j++
        }
        return (j - peakIdx) * 1000.0 / sampleRate
    }

    /** In-place radix-2 FFT. re.size must be a power of 2. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wRe = cos(ang)
            val wIm = sin(ang)
            val halfLen = len / 2
            var i = 0
            while (i < n) {
                var cRe = 1.0
                var cIm = 0.0
                for (k in 0 until halfLen) {
                    val a = i + k
                    val b = a + halfLen
                    val vRe = re[b] * cRe - im[b] * cIm
                    val vIm = re[b] * cIm + im[b] * cRe
                    re[b] = re[a] - vRe
                    im[b] = im[a] - vIm
                    re[a] += vRe
                    im[a] += vIm
                    val nRe = cRe * wRe - cIm * wIm
                    cIm = cRe * wIm + cIm * wRe
                    cRe = nRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
