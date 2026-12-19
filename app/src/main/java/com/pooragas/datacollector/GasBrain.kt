package com.pooragas.datacollector

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * PooraGas "brain": pure maths, no Android, no trained model.
 *
 * 1. Curve      : tap-pitch ratio  <->  kg left. Starts from published cylinder data,
 *                 then LEARNS this home's own curve from every cylinder that runs out.
 * 2. GasFilter  : a 2-state Kalman filter (kg left, kg used per day). Each check blends
 *                 the sound reading with the usage prediction, trusting whichever is more
 *                 reliable right now (sound in the upper half, usage near empty).
 * 3. Learning   : weigh checks and "gas finished" events update the curve and usage rate.
 */

const val FULL_KG_STD = 14.2
private const val DAY_MS = 86_400_000.0

/** Fill knots are fixed; the shift at each knot is learned (0 = full sound, 1 = empty sound). */
val CURVE_FILL = doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)
val DEFAULT_SHIFT = doubleArrayOf(1.0, 0.91, 0.765, 0.3825, 0.0)
const val DEFAULT_EMPTY_RATIO = 1.25

data class Curve(
    val shift: DoubleArray = DEFAULT_SHIFT.copyOf(),
    val emptyRatio: Double = DEFAULT_EMPTY_RATIO,
    val learned: Int = 0            // how many real data events taught it
) {
    fun shiftFromFill(fill: Double): Double {
        val f = fill.coerceIn(0.0, 1.0)
        for (i in 0 until CURVE_FILL.size - 1) {
            if (f <= CURVE_FILL[i + 1]) {
                val t = (f - CURVE_FILL[i]) / (CURVE_FILL[i + 1] - CURVE_FILL[i])
                return shift[i] + t * (shift[i + 1] - shift[i])
            }
        }
        return shift.last()
    }

    fun fillFromShift(s: Double): Double {
        val x = s.coerceIn(0.0, 1.0)
        for (i in 0 until CURVE_FILL.size - 1) {
            val s0 = shift[i]; val s1 = shift[i + 1]        // s0 >= s1
            if (x <= s0 && x >= s1) {
                val t = if (s0 - s1 < 1e-9) 0.0 else (s0 - x) / (s0 - s1)
                return CURVE_FILL[i] + t * (CURVE_FILL[i + 1] - CURVE_FILL[i])
            }
        }
        return if (x > shift[0]) 0.0 else 1.0
    }

    fun kgFromRatio(ratio: Double, er: Double = emptyRatio): Double {
        val s = ((ratio - 1.0) / (er - 1.0)).coerceIn(0.0, 1.0)
        return fillFromShift(s) * FULL_KG_STD
    }

    fun ratioFromKg(kg: Double): Double = 1.0 + shiftFromFill(kg / FULL_KG_STD) * (emptyRatio - 1.0)

    /**
     * How uncertain a sound reading is, in kg (1 standard deviation).
     * Three parts: tap/placement noise, unknown empty ratio, and curve-shape error.
     * All shrink as the home's curve is learned.
     */
    fun soundSigmaKg(ratio: Double): Double {
        val sigmaRatio = 0.003                       // ~2 Hz day-to-day (temperature, placement)
        val dr = 0.002
        val slope = abs(kgFromRatio(ratio + dr) - kgFromRatio(ratio - dr)) / (2 * dr)
        val sigmaE = 0.02 / sqrt(1.0 + learned)
        val de = 0.01
        val dkgdE = abs(kgFromRatio(ratio, emptyRatio + de) - kgFromRatio(ratio, emptyRatio - de)) / (2 * de)
        val model = 1.0 / sqrt(1.0 + learned)
        val v = (sigmaRatio * slope).let { it * it } + (sigmaE * dkgdE).let { it * it } + model * model
        return sqrt(v).coerceIn(0.2, 7.0)
    }

    /** One real point (fill fraction, ratio) teaches the curve. */
    fun learnPoint(fill: Double, ratio: Double): Curve {
        if (fill < 0.06) {                           // effectively empty -> teaches the empty ratio
            if (ratio !in 1.10..1.45) return this
            val e = (emptyRatio * (learned + 1) + ratio) / (learned + 2)
            return copy(emptyRatio = e, learned = learned + 1)
        }
        if (fill > 0.97) return this                  // full is the reference: nothing to learn
        val s = ((ratio - 1.0) / (emptyRatio - 1.0)).coerceIn(0.0, 1.0)
        // Update the nearest interior knot.
        var k = 1
        for (i in 1..3) if (abs(CURVE_FILL[i] - fill) < abs(CURVE_FILL[k] - fill)) k = i
        val ns = shift.copyOf()
        // Move that knot so the curve passes closer to this point at this fill.
        val predicted = shiftFromFill(fill)
        val w = 1.0 / (learned + 2)
        ns[k] = ns[k] + w * (s - predicted)
        return copy(shift = monotone(ns), learned = learned + 1)
    }

    /**
     * A whole cylinder from full to "flame went out" teaches the curve without any scale.
     * Assumes use was roughly steady over its life, so kg falls linearly in time.
     * points = (days since start, ratio); endDays = when the gas finished.
     */
    fun learnCylinder(points: List<Pair<Double, Double>>, endDays: Double, endRatio: Double, startKg: Double): Curve {
        // A whole cylinder is one strong lesson: the first one counts for 2/3, later ones less.
        val w = 1.0 / (learned + 1.5)
        val e = if (endRatio in 1.10..1.45) emptyRatio + w * (endRatio - emptyRatio) else emptyRatio
        if (endDays < 5.0 || points.size < 4) return copy(emptyRatio = e, learned = learned + 1)
        // Average the measured shift near each interior knot.
        val sum = DoubleArray(CURVE_FILL.size); val cnt = IntArray(CURVE_FILL.size)
        for ((d, r) in points) {
            val kg = startKg * (1.0 - (d / endDays)).coerceIn(0.0, 1.0)
            val fill = kg / FULL_KG_STD
            val s = ((r - 1.0) / (e - 1.0)).coerceIn(0.0, 1.0)
            for (k in 1..3) if (abs(fill - CURVE_FILL[k]) <= 0.125) { sum[k] += s; cnt[k]++ }
        }
        val ns = shift.copyOf()
        for (k in 1..3) if (cnt[k] >= 2) ns[k] = ns[k] + w * (sum[k] / cnt[k] - ns[k])
        return Curve(monotone(ns), e, learned + 1)
    }

    private fun monotone(s: DoubleArray): DoubleArray {
        s[0] = 1.0; s[s.size - 1] = 0.0
        for (i in 1 until s.size - 1) s[i] = s[i].coerceIn(0.02, 0.99)
        for (i in 1 until s.size - 1) s[i] = min(s[i], s[i - 1] - 0.01)   // keep falling as fill rises
        for (i in s.size - 2 downTo 1) s[i] = max(s[i], s[i + 1] + 0.01)
        return s
    }

    fun encode(): String = shift.joinToString(",") + "|" + emptyRatio + "|" + learned

    companion object {
        fun decode(s: String?): Curve {
            if (s.isNullOrBlank()) return Curve()
            return try {
                val p = s.split("|")
                val sh = p[0].split(",").map { it.toDouble() }.toDoubleArray()
                if (sh.size != CURVE_FILL.size) Curve() else Curve(sh, p[1].toDouble(), p[2].toInt())
            } catch (_: Exception) { Curve() }
        }
    }
}

/** Kalman filter on (kg left, kg used per day). */
data class GasFilter(
    var kg: Double,
    var rate: Double,
    var p00: Double,
    var p01: Double,
    var p11: Double,
    var tMs: Long
) {
    val sigmaKg get() = sqrt(max(p00, 0.0))
    fun daysLeft() = kg / max(rate, 0.05)

    /** Move forward in time: gas is used at the learned rate; uncertainty grows. */
    fun predict(nowMs: Long) {
        val dt = (nowMs - tMs) / DAY_MS
        if (dt <= 0) return
        val qKg = 0.04       // (0.2 kg)^2 per day: cooking varies day to day
        val qRate = 0.0004   // (0.02 kg/day)^2 per day: habits change slowly
        kg = max(0.0, kg - rate * dt)
        val n00 = p00 - 2 * dt * p01 + dt * dt * p11 + qKg * dt
        val n01 = p01 - dt * p11
        val n11 = p11 + qRate * dt
        p00 = n00; p01 = n01; p11 = n11
        tMs = nowMs
    }

    /** Blend in a measurement z (kg) with standard deviation sigma (kg). */
    fun update(z: Double, sigma: Double) {
        val s = p00 + sigma * sigma
        val k0 = p00 / s
        val k1 = p01 / s
        val y = z - kg
        kg = (kg + k0 * y).coerceIn(0.0, FULL_KG_STD + 0.5)
        rate = (rate + k1 * y).coerceIn(0.05, 3.0)
        val n00 = (1 - k0) * p00
        val n01 = (1 - k0) * p01
        val n11 = p11 - k1 * p01
        p00 = max(n00, 1e-4); p01 = n01; p11 = max(n11, 1e-6)
    }

    fun encode() = "$kg,$rate,$p00,$p01,$p11,$tMs"

    companion object {
        /** A new cylinder: we know kg well, and the rate from this home's past cylinders. */
        fun start(startKg: Double, priorRate: Double, nowMs: Long) =
            GasFilter(startKg, priorRate, 0.15 * 0.15, 0.0, (priorRate * 0.5).let { it * it }, nowMs)

        fun decode(s: String?): GasFilter? {
            if (s.isNullOrBlank()) return null
            return try {
                val p = s.split(",")
                GasFilter(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toLong())
            } catch (_: Exception) { null }
        }
    }
}
