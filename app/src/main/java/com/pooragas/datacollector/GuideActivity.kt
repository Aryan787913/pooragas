package com.pooragas.datacollector

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import java.util.Locale
import kotlin.math.abs

/**
 * First-run guide: 4 cards (what you need, where to tap, how to tap, where to put
 * the phone). Swipe or press Next. Each card is read aloud in Hindi or English.
 * Opened on first launch, from "How to tap" in Settings, and from "?" while listening.
 */
class GuideActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private class Card(
        val image: Int,
        val titleEn: String, val titleHi: String,
        val bodyEn: String, val bodyHi: String
    )

    private val cards = listOf(
        Card(
            R.drawable.guide_need,
            "What you need", "क्या चाहिए",
            "A steel spoon. A quiet room: fan, mixer and TV off. The cylinder standing upright on the floor. This app is for steel cylinders only.",
            "एक स्टील का चम्मच। शांत कमरा: पंखा, मिक्सर और टीवी बंद। सिलेंडर फ़र्श पर सीधा खड़ा हो। यह ऐप सिर्फ़ स्टील सिलेंडर के लिए है।"
        ),
        Card(
            R.drawable.guide_where,
            "Where to tap", "कहाँ टैप करें",
            "Tap the middle of the body, about a hand to a forearm above the floor (10 to 40 cm). Not the top dome, the collar, the bottom ring or the weld line. Draw a dot there with a marker or stick a small sticker, and always tap that same dot.",
            "सिलेंडर के बीच वाले हिस्से पर टैप करें, फ़र्श से लगभग एक बालिश्त से एक हाथ ऊपर (10 से 40 सेंटीमीटर)। ऊपर के गोल हिस्से, कॉलर, नीचे की रिंग या वेल्ड की लाइन पर नहीं। वहाँ मार्कर से एक बिंदु बना लें या छोटा स्टिकर लगा दें, और हर बार उसी बिंदु पर टैप करें।"
        ),
        Card(
            R.drawable.guide_how,
            "How to tap", "कैसे टैप करें",
            "One light flick with the back of the spoon, like knocking on a door, then lift it away so it rings. Don't press or hold the spoon on it. Don't touch the cylinder with your other hand.",
            "चम्मच के पीछे वाले हिस्से से एक हल्की चोट करें, जैसे दरवाज़ा खटखटाते हैं, और चम्मच तुरंत हटा लें ताकि आवाज़ गूँजे। चम्मच को दबाकर या टिकाकर न रखें। दूसरे हाथ से सिलेंडर को न छुएँ।"
        ),
        Card(
            R.drawable.guide_phone,
            "Where to put the phone", "फ़ोन कहाँ रखें",
            "Lay the phone on a folded towel on the floor, about one hand away (15 cm), screen up. Don't hold it. Then press 'Tap to check gas', wait for the buzz and tap 5 times.",
            "फ़ोन को मुड़े हुए तौलिये पर फ़र्श पर रखें, सिलेंडर से लगभग एक बालिश्त (15 सेंटीमीटर) दूर, स्क्रीन ऊपर की ओर। फ़ोन हाथ में न पकड़ें। फिर 'Tap to check gas' दबाएँ, बज़ के बाद 5 बार टैप करें।"
        )
    )

    private val prefs by lazy { getSharedPreferences("pooragas", Context.MODE_PRIVATE) }
    private var index = 0
    private var hindi = true
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private lateinit var card: View
    private lateinit var stepText: TextView
    private lateinit var image: ImageView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var hearBtn: Button
    private lateinit var langBtn: Button
    private lateinit var skipBtn: Button
    private lateinit var backBtn: Button
    private lateinit var nextBtn: Button
    private lateinit var dots: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        // Seen once counts as seen; it can always be reopened from Settings.
        prefs.edit().putBoolean("guideSeen", true).apply()
        hindi = prefs.getString("lang", "hi") != "en"
        index = savedInstanceState?.getInt("index", 0) ?: 0

        card = findViewById(R.id.guideCard)
        stepText = findViewById(R.id.guideStep)
        image = findViewById(R.id.guideImage)
        title = findViewById(R.id.guideTitle)
        body = findViewById(R.id.guideBody)
        hearBtn = findViewById(R.id.guideHear)
        langBtn = findViewById(R.id.guideLang)
        skipBtn = findViewById(R.id.guideSkip)
        backBtn = findViewById(R.id.guideBack)
        nextBtn = findViewById(R.id.guideNext)
        dots = findViewById(R.id.guideDots)

        for (i in cards.indices) {
            val d = View(this)
            val size = (10 * resources.displayMetrics.density).toInt()
            val lp = LinearLayout.LayoutParams(size, size)
            lp.marginStart = size / 2
            lp.marginEnd = size / 2
            d.layoutParams = lp
            dots.addView(d)
        }

        backBtn.setOnClickListener { go(index - 1) }
        nextBtn.setOnClickListener { if (index == cards.lastIndex) finish() else go(index + 1) }
        skipBtn.setOnClickListener { finish() }
        hearBtn.setOnClickListener { speakCard() }
        langBtn.setOnClickListener {
            hindi = !hindi
            prefs.edit().putString("lang", if (hindi) "hi" else "en").apply()
            show(animate = false)
            speakCard()
        }

        // Swipe left / right to change card
        val swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                if (abs(dx) < 80 * resources.displayMetrics.density || abs(vx) < abs(vy)) return false
                if (dx < 0 && index < cards.lastIndex) go(index + 1)
                else if (dx > 0 && index > 0) go(index - 1)
                return true
            }
        })
        card.setOnTouchListener { v, e ->
            val handled = swipe.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP && !handled) v.performClick()
            handled
        }

        tts = TextToSpeech(this, this)
        show(animate = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("index", index)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        speakCard()
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun go(i: Int) {
        if (i < 0 || i > cards.lastIndex || i == index) return
        val forward = i > index
        index = i
        show(animate = true, forward = forward)
        speakCard()
    }

    private fun show(animate: Boolean, forward: Boolean = true) {
        val c = cards[index]
        val n = cards.size
        stepText.text = if (hindi) "${n} में से ${index + 1}" else "${index + 1} of $n"
        image.setImageResource(c.image)
        title.text = if (hindi) c.titleHi else c.titleEn
        body.text = if (hindi) c.bodyHi else c.bodyEn
        val font = if (hindi) R.font.noto_devanagari_semibold else R.font.inter_regular
        body.typeface = ResourcesCompat.getFont(this, font)
        title.typeface = ResourcesCompat.getFont(this, if (hindi) R.font.noto_devanagari_semibold else R.font.sora_bold)
        hearBtn.text = if (hindi) "फिर से सुनें" else "Hear again"
        langBtn.text = if (hindi) "English" else "हिंदी"
        langBtn.contentDescription = if (hindi) "Switch to English" else "हिंदी में बदलें"
        skipBtn.text = if (hindi) "छोड़ें" else "Skip"
        backBtn.text = if (hindi) "पीछे" else "Back"
        backBtn.visibility = if (index == 0) View.INVISIBLE else View.VISIBLE
        nextBtn.text = when {
            index == cards.lastIndex -> if (hindi) "शुरू करें" else "Start"
            else -> if (hindi) "आगे" else "Next"
        }
        for (i in 0 until dots.childCount) {
            dots.getChildAt(i).setBackgroundResource(
                if (i == index) R.drawable.guide_dot_on else R.drawable.guide_dot_off
            )
        }
        card.contentDescription = null
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val shift = 24 * resources.displayMetrics.density
            card.alpha = 0f
            card.translationX = if (forward) shift else -shift
            card.animate().alpha(1f).translationX(0f).setDuration(240).start()
        }
    }

    private fun speakCard() {
        if (!ttsReady) return
        val c = cards[index]
        val r = tts?.setLanguage(if (hindi) Locale("hi", "IN") else Locale("en", "IN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) return
        val text = (if (hindi) c.titleHi else c.titleEn) + ". " + (if (hindi) c.bodyHi else c.bodyEn)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "guide")
    }
}
