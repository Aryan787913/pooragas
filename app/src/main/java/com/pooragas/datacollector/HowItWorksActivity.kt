package com.pooragas.datacollector

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat

/**
 * How PooraGas works, how accurate it is, steel only, privacy, and what to do
 * if you smell gas. Static text in Hindi or English. Opened from the "i" on
 * the main card.
 */
class HowItWorksActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("pooragas", Context.MODE_PRIVATE) }
    private var hindi = true
    private val englishFont = HashMap<Int, Typeface?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_how)
        hindi = prefs.getString("lang", "hi") != "en"
        findViewById<Button>(R.id.howBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.howLang).setOnClickListener {
            hindi = !hindi
            prefs.edit().putString("lang", if (hindi) "hi" else "en").apply()
            fill()
        }
        fill()
    }

    private fun fill() {
        fun t(id: Int, en: String, hi: String) {
            val v = findViewById<TextView>(id)
            v.text = if (hindi) hi else en
            val original = englishFont.getOrPut(id) { v.typeface }
            v.typeface = if (hindi) ResourcesCompat.getFont(this, R.font.noto_devanagari_semibold) else original
        }
        findViewById<Button>(R.id.howBack).text = if (hindi) "‹ वापस" else "‹ Back"
        findViewById<Button>(R.id.howLang).text = if (hindi) "English" else "हिंदी"

        t(R.id.howTitle, "How PooraGas works", "PooraGas कैसे काम करता है")
        t(R.id.howStep1,
            "1. You tap. A full cylinder rings low, an empty one rings high, like a glass of water.",
            "1. आप टैप करते हैं। भरा सिलेंडर भारी (नीची) आवाज़ में बजता है, खाली सिलेंडर पतली (ऊँची) आवाज़ में, जैसे पानी का गिलास।")
        t(R.id.howStep2,
            "2. Your phone's mic hears the ring 48,000 times a second and finds its pitch.",
            "2. फ़ोन का माइक इस आवाज़ को एक सेकंड में 48,000 बार सुनता है और उसका सुर (पिच) निकालता है।")
        t(R.id.howStep3,
            "3. PooraGas compares it with this cylinder's full pitch and your daily usage, and learns your home with every cylinder.",
            "3. PooraGas इसे इस सिलेंडर की भरी हालत वाली आवाज़ और आपके रोज़ के इस्तेमाल से मिलाता है, और हर सिलेंडर के साथ आपके घर के बारे में सीखता है।")

        t(R.id.howAccTitle, "How accurate is it?", "यह कितना सटीक है?")
        t(R.id.howAcc,
            "This is an estimate, not a weight. It is most precise when the cylinder is more than half full and rougher near empty. " +
                "In our simulation, the first cylinder was off by about 1 kg on average, and about 0.7 kg after learning from one finished cylinder. " +
                "The ± number shows how sure it is. Book your refill early. For an exact weight, use a scale.",
            "यह अनुमान है, वज़न नहीं। सिलेंडर आधे से ज़्यादा भरा हो तो अनुमान सबसे सटीक होता है, और खाली होने के पास कम सटीक। " +
                "हमारे सिमुलेशन में पहले सिलेंडर पर औसत अंतर लगभग 1 किलो था, और एक सिलेंडर खत्म होने के बाद सीखकर लगभग 0.7 किलो। " +
                "± वाला नंबर बताता है कि अनुमान कितना पक्का है। रिफ़िल जल्दी बुक करें। सही वज़न के लिए तराज़ू का इस्तेमाल करें।")
        t(R.id.howDelivery,
            "Delivery check compares a new cylinder's ring with your past full cylinders. It only catches big differences, and a cylinder can sound different for other reasons, so the scale decides.",
            "डिलीवरी जांच नए सिलेंडर की आवाज़ को आपके पिछले भरे सिलेंडरों से मिलाती है। यह सिर्फ़ बड़े अंतर पकड़ती है, और आवाज़ दूसरी वजहों से भी बदल सकती है, इसलिए फ़ैसला तराज़ू करता है।")

        t(R.id.howSteel,
            "Works on steel cylinders only. Never tap a composite cylinder.",
            "सिर्फ़ स्टील सिलेंडर के लिए। कंपोज़िट सिलेंडर पर कभी टैप न करें।")
        t(R.id.howPrivacy,
            "No account needed. Your data stays on your phone.",
            "कोई अकाउंट नहीं चाहिए। आपका डेटा आपके फ़ोन में ही रहता है।")

        t(R.id.howLeakTitle, "If you smell gas", "अगर गैस की गंध आए")
        t(R.id.howLeak,
            "PooraGas cannot smell gas. Turn the regulator off. Don't operate any switch or light a flame. Open doors and windows. " +
                "Call 1906 from outside: the 24x7 LPG emergency helpline.",
            "PooraGas गैस की गंध नहीं पहचान सकता। रेगुलेटर बंद करें। कोई स्विच न चलाएँ और आग न जलाएँ। दरवाज़े और खिड़कियाँ खोलें। " +
                "बाहर जाकर 1906 पर कॉल करें: यह चौबीसों घंटे चलने वाली LPG आपातकालीन हेल्पलाइन है।")
    }
}
