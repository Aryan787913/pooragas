package com.pooragas.datacollector

import android.animation.ValueAnimator
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatTextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/*
 * PooraGas "Ember glass" look. Presentation only: these views react to what
 * GasActivity already sets (gauge.progress, kgText.text, daysText.text,
 * statusText.text, historyText.text). No app logic lives here.
 * Every animation is skipped when the phone's animations are turned off.
 */

private fun View.dp(v: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

private fun motionOn(): Boolean = ValueAnimator.areAnimatorsEnabled()

private val ORANGE = 0xFFFB923C.toInt()
private val CREAM = 0xFFFFF7ED.toInt()

// ---------------------------------------------------------------------------
// 1. Cylinder gauge: keeps id "gauge" and stays a ProgressBar for GasActivity.
// ---------------------------------------------------------------------------
class CylinderGaugeView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.progressBarStyleHorizontal
) : ProgressBar(context, attrs, defStyleAttr) {

    private var ready = false
    private var level = 0f
    private var phase = 0f
    private var levelAnim: ValueAnimator? = null
    private var firstSet = true
    private var waveAnim: ValueAnimator? = null
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Path()
    private val wave = Path()
    private val box = RectF()
    private val cap = RectF()
    private val shine = RectF()

    init {
        isIndeterminate = false
        max = 100
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = dp(1f)
        strokePaint.color = 0x38FFFFFF
        bodyPaint.color = 0x0FFFFFFF   // empty glass: 6% white
        shinePaint.color = 0x26FFFFFF
        capPaint.color = 0x33FFFFFF
        level = progress / 100f
        ready = true
    }

    /** GasActivity sets gauge.progress; we animate the liquid to the new level. */
    override fun setProgress(progress: Int) {
        super.setProgress(progress)
        if (!ready) return
        val target = progress.coerceIn(0, 100) / 100f
        levelAnim?.cancel()
        if (!motionOn()) {
            level = target
            invalidate()
            return
        }
        val anim = ValueAnimator.ofFloat(level, target)
        anim.duration = 800
        // Screen open: fill at once. After a check: wait for the tick and the kg count-up.
        anim.startDelay = if (firstSet) 0L else 1000L
        firstSet = false
        anim.interpolator = DecelerateInterpolator(2f)
        anim.addUpdateListener { a ->
            level = a.animatedValue as Float
            invalidate()
        }
        anim.start()
        levelAnim = anim
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!motionOn()) return
        val anim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat())
        anim.duration = 2400
        anim.repeatCount = ValueAnimator.INFINITE
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { a ->
            phase = a.animatedValue as Float
            invalidate()
        }
        anim.start()
        waveAnim = anim
    }

    override fun onDetachedFromWindow() {
        waveAnim?.cancel()
        waveAnim = null
        levelAnim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun liquidColors(f: Float): IntArray = when {
        f > 0.5f -> intArrayOf(0xFFFDBA74.toInt(), 0xFFEA580C.toInt())   // warm orange
        f >= 0.2f -> intArrayOf(0xFFFCD34D.toInt(), 0xFFB45309.toInt())  // amber
        else -> intArrayOf(0xFFFCA5A5.toInt(), 0xFFB91C1C.toInt())       // red
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Valve collar on top
        val capH = dp(12f)
        val capW = w * 0.42f
        cap.set((w - capW) / 2f, 0f, (w + capW) / 2f, capH + dp(8f))
        canvas.drawRoundRect(cap, dp(6f), dp(6f), capPaint)

        // Glass body
        val r = w * 0.36f
        val rb = r * 0.6f
        box.set(dp(1f), capH, w - dp(1f), h - dp(1f))
        body.reset()
        body.addRoundRect(box, floatArrayOf(r, r, r, r, rb, rb, rb, rb), Path.Direction.CW)
        canvas.drawPath(body, bodyPaint)

        val saved = canvas.save()
        canvas.clipPath(body)

        // Liquid with a gentle wave
        val surface = box.bottom - box.height() * level
        val amp = if (level > 0.02f && level < 0.98f) dp(4f) else 0f
        wave.reset()
        wave.moveTo(box.left, surface)
        val step = dp(4f)
        var x = box.left
        while (x <= box.right + step) {
            val t = (x - box.left) / box.width()
            wave.lineTo(x, surface + amp * sin(t * 2f * PI.toFloat() * 1.3f + phase))
            x += step
        }
        wave.lineTo(box.right, box.bottom)
        wave.lineTo(box.left, box.bottom)
        wave.close()
        val c = liquidColors(level)
        liquidPaint.shader = LinearGradient(0f, surface, 0f, box.bottom, c[0], c[1], Shader.TileMode.CLAMP)
        canvas.drawPath(wave, liquidPaint)

        // Soft inner glow at the surface; pulses slowly when low
        val strength = if (level < 0.2f) 0.55f + 0.45f * sin(phase) else 0.6f
        val alpha = (strength * 110f).toInt().coerceIn(0, 255)
        glowPaint.shader = RadialGradient(
            box.centerX(), surface, box.width() * 0.9f,
            (alpha shl 24) or (c[0] and 0x00FFFFFF), 0x00000000, Shader.TileMode.CLAMP
        )
        canvas.drawRect(box, glowPaint)

        // Glass shine stripe on the left
        shine.set(box.left + box.width() * 0.14f, box.top + dp(14f),
            box.left + box.width() * 0.14f + dp(10f), box.bottom - dp(18f))
        canvas.drawRoundRect(shine, dp(5f), dp(5f), shinePaint)

        canvas.restoreToCount(saved)
        canvas.drawPath(body, strokePaint)
    }
}

// ---------------------------------------------------------------------------
// 2. Big kg number with count-up. GasActivity writes "7.1 kg ±0.5";
//    we show 7.1 large, "kg" smaller and "±0.5" small and soft.
// ---------------------------------------------------------------------------
class KgTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private var ready = false
    private var shown = Double.NaN
    private var anim: ValueAnimator? = null
    private var firstSet = true

    init {
        ready = true
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        if (!ready || text == null) {
            super.setText(text, type)
            return
        }
        val s = text.toString()
        val m = NUMBER.find(s)
        if (m == null) {
            anim?.cancel()
            super.setText(text, type)
            return
        }
        val target = m.value.toDouble()
        val rest = s.substring(m.range.last + 1)
        anim?.cancel()
        val from = if (shown.isNaN()) target else shown
        if (!motionOn() || from == target) {
            firstSet = false
            shown = target
            super.setText(styled(target, rest), BufferType.SPANNABLE)
            return
        }
        val a = ValueAnimator.ofFloat(from.toFloat(), target.toFloat())
        a.duration = 800
        a.startDelay = if (firstSet) 0L else 300L
        firstSet = false
        a.interpolator = DecelerateInterpolator(2f)
        a.addUpdateListener { v ->
            shown = (v.animatedValue as Float).toDouble()
            showStyled(styled(shown, rest))
        }
        a.start()
        anim = a
    }

    private fun showStyled(cs: CharSequence) {
        super.setText(cs, BufferType.SPANNABLE)
    }

    private fun styled(v: Double, rest: String): CharSequence {
        val num = String.format(Locale.US, "%.1f", v)
        val sb = SpannableStringBuilder(num).append(rest)
        val pm = rest.indexOf('\u00B1')
        val unitEnd = if (pm >= 0) num.length + pm else sb.length
        if (unitEnd > num.length) {
            sb.setSpan(RelativeSizeSpan(0.36f), num.length, unitEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (pm >= 0 && sb.length > num.length + pm) {
            sb.setSpan(RelativeSizeSpan(0.24f), num.length + pm, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(0xA6FFF7ED.toInt()), num.length + pm, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    companion object {
        private val NUMBER = Regex("""^\d+(\.\d+)?""")
    }
}

// ---------------------------------------------------------------------------
// 3. "About 18 days left" + a soft second line "Refill by 3 Jan"
//    (today + days − 3, the same 3-day lead time the refill alert uses).
// ---------------------------------------------------------------------------
class DaysTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private var ready = false

    init {
        ready = true
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        if (!ready || text == null) {
            super.setText(text, type)
            return
        }
        val m = DAYS.find(text.toString())
        if (m == null) {
            super.setText(text, type)
            return
        }
        val days = m.groupValues[1].toInt()
        val line2 = if (days <= 3) "Refill now" else {
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, days - 3)
            "Refill by " + SimpleDateFormat("d MMM", Locale.US).format(cal.time)
        }
        val sb = SpannableStringBuilder(text).append("\n").append(line2)
        val start = sb.length - line2.length
        sb.setSpan(RelativeSizeSpan(0.62f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(0xA6FFF7ED.toInt()), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        super.setText(sb, BufferType.SPANNABLE)
    }

    companion object {
        private val DAYS = Regex("""About (\d+) days left""")
    }
}

// ---------------------------------------------------------------------------
// 4. "Details" chip: first child is the chip; the rest open and close on tap.
// ---------------------------------------------------------------------------
class DetailsChipLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private var open = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        orientation = VERTICAL
        val chip = getChildAt(0) ?: return
        for (i in 1 until childCount) getChildAt(i).visibility = GONE
        val label = (chip as? TextView)?.text?.toString() ?: ""
        chip.setOnClickListener {
            open = !open
            for (i in 1 until childCount) getChildAt(i).visibility = if (open) VISIBLE else GONE
            if (label == "Details") (chip as? TextView)?.text = if (open) "Hide details" else "Details"
        }
    }
}

// ---------------------------------------------------------------------------
// 5. Five tap dots over the main button while listening. Reads the progress
//    text GasActivity already writes ("Tap your marked spot: 3 of 5").
//    A skipped tap flashes the next dot red for 600 ms, then it is empty
//    again, so the dots always match "N of 5". After the 5th tap a short
//    tick shows. The small wave is a listening animation, not live sound.
// ---------------------------------------------------------------------------
class TapDotsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val wavePath = Path()
    private var filled = 0
    private var shakeIndex = -1
    private var shakeX = 0f
    private var phase = 0f
    private var loop: ValueAnimator? = null
    private var status: TextView? = null
    private var showTick = false
    private val tickPath = Path()
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            onStatus(s?.toString() ?: "")
        }
    }

    init {
        bgPaint.color = 0x24FFFFFF
        dotPaint.color = ORANGE
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(2f)
        ringPaint.color = 0x66FFFFFF
        wavePaint.style = Paint.Style.STROKE
        wavePaint.strokeWidth = dp(2f)
        wavePaint.strokeCap = Paint.Cap.ROUND
        wavePaint.color = 0x99FB923C.toInt()
        textPaint.color = CREAM
        textPaint.textSize = dp(12f)
        textPaint.textAlign = Paint.Align.CENTER
        tickPaint.style = Paint.Style.STROKE
        tickPaint.strokeWidth = dp(4f)
        tickPaint.strokeCap = Paint.Cap.ROUND
        tickPaint.strokeJoin = Paint.Join.ROUND
        tickPaint.color = ORANGE
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val tv: TextView? = rootView.findViewById(R.id.statusText)
        tv?.addTextChangedListener(watcher)
        status = tv
    }

    override fun onDetachedFromWindow() {
        status?.removeTextChangedListener(watcher)
        status = null
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun onStatus(s: String) {
        val m = PROGRESS.find(s)
        if (m == null) {
            stopLoop()
            if (visibility == VISIBLE && filled >= 5) {
                // All 5 taps heard: short tick, then the result animates in.
                showTick = true
                invalidate()
                postDelayed({ showTick = false; filled = 0; visibility = GONE }, 700)
            } else {
                filled = 0
                visibility = GONE
            }
            return
        }
        val n = m.groupValues[1].toInt().coerceIn(0, 5)
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            startLoop()
        }
        filled = n
        if (s.contains("skipped")) shake(n.coerceAtMost(4))
        invalidate()
    }

    private fun startLoop() {
        if (!motionOn()) return
        stopLoop()
        val a = ValueAnimator.ofFloat(0f, (2 * PI).toFloat())
        a.duration = 1200
        a.repeatCount = ValueAnimator.INFINITE
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { v ->
            phase = v.animatedValue as Float
            invalidate()
        }
        a.start()
        loop = a
    }

    private fun stopLoop() {
        loop?.cancel()
        loop = null
    }

    private fun shake(index: Int) {
        shakeIndex = index
        shakeX = 0f
        invalidate()
        // Red for 600 ms, then back to an empty dot.
        postDelayed({ if (shakeIndex == index) { shakeIndex = -1; invalidate() } }, 600)
        if (!motionOn()) return
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 450
        a.addUpdateListener { v ->
            val t = v.animatedValue as Float
            shakeX = sin(t * 6f * PI.toFloat()) * dp(6f) * (1f - t)
            invalidate()
        }
        a.start()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        canvas.drawRoundRect(box, h / 2f, h / 2f, bgPaint)

        if (showTick) {
            val cx = w / 2f
            val cy = h / 2f
            val k = dp(10f)
            tickPath.reset()
            tickPath.moveTo(cx - k, cy)
            tickPath.lineTo(cx - k * 0.3f, cy + k * 0.7f)
            tickPath.lineTo(cx + k, cy - k * 0.7f)
            canvas.drawPath(tickPath, tickPaint)
            return
        }

        val r = dp(7f)
        val gap = dp(26f)
        val cy = h * 0.40f
        val startX = w / 2f - gap * 2f
        for (i in 0 until 5) {
            var cx = startX + gap * i
            if (i == shakeIndex) {
                cx += shakeX
                dotPaint.color = 0xFFF87171.toInt()
                canvas.drawCircle(cx, cy, r, dotPaint)
                dotPaint.color = ORANGE
            } else if (i < filled) {
                canvas.drawCircle(cx, cy, r, dotPaint)
            } else {
                canvas.drawCircle(cx, cy, r - dp(1f), ringPaint)
            }
        }

        // Listening wave under the dots
        val wy = h * 0.76f
        val left = w * 0.30f
        val right = w * 0.70f
        wavePath.reset()
        var x = left
        wavePath.moveTo(x, wy)
        while (x <= right) {
            val t = (x - left) / (right - left)
            val env = sin(t * PI.toFloat())
            wavePath.lineTo(x, wy + env * dp(4f) * sin(t * 18f + phase * 3f))
            x += dp(3f)
        }
        canvas.drawPath(wavePath, wavePaint)
    }

    companion object {
        private val PROGRESS = Regex("""(\d) of 5""")
    }
}

// ---------------------------------------------------------------------------
// 6. Main button that breathes gently while it can be pressed.
// ---------------------------------------------------------------------------
class BreathingButton @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.buttonStyle
) : AppCompatButton(context, attrs, defStyleAttr) {

    private var breath: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateBreath()
    }

    override fun onDetachedFromWindow() {
        breath?.cancel()
        breath = null
        super.onDetachedFromWindow()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        updateBreath()
    }

    private fun updateBreath() {
        val run = isEnabled && isAttachedToWindow && motionOn()
        if (!run) {
            breath?.cancel()
            breath = null
            scaleX = 1f
            scaleY = 1f
            return
        }
        if (breath != null) return
        val a = ValueAnimator.ofFloat(1f, 1.025f)
        a.duration = 1600
        a.repeatMode = ValueAnimator.REVERSE
        a.repeatCount = ValueAnimator.INFINITE
        a.addUpdateListener { v ->
            val s = v.animatedValue as Float
            scaleX = s
            scaleY = s
        }
        a.start()
        breath = a
    }
}

// ---------------------------------------------------------------------------
// 7. Background orb. Colour from android:tag (e.g. "#EA580C").
//    Android 12+: real blur (RenderEffect). Older: a soft radial glow.
// ---------------------------------------------------------------------------
class OrbView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = 0xFFEA580C.toInt()

    init {
        val t = tag as? String
        if (t != null) {
            try {
                color = Color.parseColor(t)
            } catch (_: IllegalArgumentException) {
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            setRenderEffect(RenderEffect.createBlurEffect(dp(50f), dp(50f), Shader.TileMode.DECAL))
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        if (r <= 0f) return
        paint.shader = RadialGradient(
            cx, cy, r,
            (0xB3 shl 24) or (color and 0x00FFFFFF), color and 0x00FFFFFF, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
    }
}

// ---------------------------------------------------------------------------
// 8. Column whose cards fade in and rise 12dp when the screen opens.
// ---------------------------------------------------------------------------
class RiseInLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private var played = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (played || !motionOn()) return
        played = true
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.alpha = 0f
            c.translationY = dp(12f)
            c.animate().alpha(1f).translationY(0f)
                .setStartDelay(50L * i).setDuration(420)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }
}

// ---------------------------------------------------------------------------
// 9. History list with a small kg sparkline drawn above it.
//    Reads the kg values GasActivity already writes into historyText.
// ---------------------------------------------------------------------------
class SparkHistoryTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val sparkH: Float

    init {
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = dp(2f)
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.strokeJoin = Paint.Join.ROUND
        linePaint.color = ORANGE
        dotPaint.color = ORANGE
        basePaint.color = 0x1FFFFFFF
        sparkH = dp(56f)
        setPadding(paddingLeft, paddingTop + sparkH.toInt(), paddingRight, paddingBottom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val values = ArrayList<Float>()
        for (line in text.toString().lines()) {
            val m = KG.find(line) ?: continue
            m.groupValues[1].toFloatOrNull()?.let { values.add(it) }
        }
        values.reverse()  // the list is newest first; the line runs oldest → newest
        val left = paddingLeft.toFloat() + dp(4f)
        val right = width - paddingRight.toFloat() - dp(4f)
        val top = dp(8f)
        val bottom = sparkH - dp(12f)
        canvas.drawRect(left, bottom, right, bottom + dp(1f), basePaint)
        if (values.size < 2) return
        path.reset()
        for (i in values.indices) {
            val x = left + (right - left) * i / (values.size - 1)
            val y = bottom - (bottom - top) * (values[i] / 14.2f).coerceIn(0f, 1f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (i == values.size - 1) canvas.drawCircle(x, y, dp(3.5f), dotPaint)
        }
        canvas.drawPath(path, linePaint)
    }

    companion object {
        private val KG = Regex("""\s(\d+\.\d+) kg""")
    }
}

// ---------------------------------------------------------------------------
// 10. Status line. While listening, the second line (a skipped or noisy tap
//     warning) is shown in soft red #FF8A80. GasActivity still sets the text.
// ---------------------------------------------------------------------------
class StatusTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private var ready = false

    init {
        ready = true
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        if (!ready || text == null) {
            super.setText(text, type)
            return
        }
        val s = text.toString()
        val nl = s.indexOf('\n')
        if (nl > 0 && s.substring(0, nl).contains(" of 5") && nl + 1 < s.length) {
            val sb = SpannableStringBuilder(s)
            sb.setSpan(ForegroundColorSpan(WARN), nl + 1, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            super.setText(sb, BufferType.SPANNABLE)
        } else {
            super.setText(text, type)
        }
    }

    companion object {
        private val WARN = 0xFFFF8A80.toInt()
    }
}

// ---------------------------------------------------------------------------
// 11. Bottom sheet for "Weigh it" and settings. The views inside keep their
//     IDs, so GasActivity finds them as before. Opened by R.id.settingsBtn;
//     closed by tapping the dark area or pressing Back.
// ---------------------------------------------------------------------------
class SheetLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private var isOpen = false
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { close() }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        isClickable = true
        setOnClickListener { close() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rootView.findViewById<View>(R.id.settingsBtn)?.setOnClickListener { open() }
        findActivity()?.onBackPressedDispatcher?.addCallback(back)
    }

    override fun onDetachedFromWindow() {
        back.remove()
        super.onDetachedFromWindow()
    }

    private fun findActivity(): ComponentActivity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is ComponentActivity) return c
            c = c.baseContext
        }
        return null
    }

    private fun panel(): View? = if (childCount > 0) getChildAt(0) else null

    fun open() {
        if (isOpen) return
        isOpen = true
        back.isEnabled = true
        val p = panel() ?: return
        visibility = VISIBLE
        if (!motionOn()) return
        alpha = 0f
        p.alpha = 0f
        p.post {
            p.translationY = p.height.toFloat()
            p.alpha = 1f
            animate().alpha(1f).setDuration(200).start()
            p.animate().translationY(0f).setDuration(320)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        back.isEnabled = false
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        val p = panel()
        if (p == null || !motionOn()) {
            visibility = GONE
            return
        }
        animate().alpha(0f).setDuration(220).start()
        p.animate().translationY(p.height.toFloat()).setDuration(220)
            .withEndAction { visibility = GONE; p.translationY = 0f }
            .start()
    }
}
