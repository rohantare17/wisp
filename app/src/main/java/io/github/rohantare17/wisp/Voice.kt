package io.github.rohantare17.wisp

import android.Manifest
import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min
import io.github.rohantare17.wisp.MainActivity.*
import io.github.rohantare17.wisp.MainActivity.Companion.EXTRA_START_MONITOR
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_TRIP
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_PARK
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_AUDIO
import io.github.rohantare17.wisp.MainActivity.Companion.REQ_LOCATION_CONVO
import io.github.rohantare17.wisp.MainActivity.Companion.WATCH_COUNT

// Part of MainActivity, split out by screen (docs/ARCHITECTURE.md). State lives in MainActivity.


/** Voice language: English by default with Dutch allowed; long-press the mic to make Dutch primary. */
internal fun MainActivity.voiceLang(): String = Store.prefs(this).getString("voice_lang", "en-GB") ?: "en-GB"

internal fun MainActivity.toggleVoiceLang(): Boolean {
    val next = if (voiceLang() == "nl-NL") "en-GB" else "nl-NL"
    Store.prefs(this).edit().putString("voice_lang", next).apply()
    toast(if (next == "nl-NL") "🎤 Voice: Nederlands (Dutch). Best for place names." else "🎤 Voice: English")
    return true
}

/** Smart voice (Whisper, on the phone) when downloaded; otherwise the phone's own voice input. */
internal fun MainActivity.listen(prompt: String, onText: (String) -> Unit) {
    when {
        Whisper.hasModel(this) -> listenWhisper(prompt, onText)
        Whisper.available() && !Store.prefs(this).getBoolean("voice_offered", false) -> {
            Store.prefs(this).edit().putBoolean("voice_offered", true).apply()
            MaterialAlertDialogBuilder(this)
                .setTitle("🎤 Smart voice")
                .setMessage("Understands English with Dutch place names, like \"Park near Winkelcentrum Woensel\".\n\n" +
                    "Free, no account. One-time ${Whisper.SIZE_MB} MB download (Wi-Fi recommended). Runs on your phone; your voice never leaves it.")
                .setPositiveButton("Download") { _, _ -> toggleVoiceModel() }
                .setNegativeButton("Not now") { _, _ -> googleListen(prompt, onText) }
                .show()
        }
        else -> googleListen(prompt, onText)
    }
}

internal fun MainActivity.voiceVocabulary(): String {
    val names = LinkedHashSet<String>()
    Store.favs(this).forEach { f -> names.add(f.name); names.add(f.address.substringBefore(",")) }
    listOfNotNull(
        if (queryReady) query.text?.toString() else null,
        if (parkQueryReady) parkQuery.text?.toString() else null,
        if (tripToReady) tripTo.text?.toString() else null,
    ).forEach { names.add(it) }
    names.addAll(listOf("Eindhoven", "Eindhoven Centraal", "Woensel", "Winkelcentrum Woensel", "Strijp-S",
        "Veldhoven", "Best", "Son en Breugel", "Helmond", "'s-Hertogenbosch", "Tilburg", "Utrecht", "Amsterdam",
        "Rotterdam", "Den Haag", "Schiphol", "Zuidas"))
    val list = names.map { it.trim() }.filter { it.length in 2..40 }.joinToString(", ")
    return "Places in the Netherlands: " + list.take(500) + "."
}

/** Record until the speaker pauses, then transcribe on the phone with Whisper. */
internal fun MainActivity.listenWhisper(prompt: String, onText: (String) -> Unit) {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        pendingVoice = prompt to onText
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        return
    }
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setPadding(dp(24), dp(8), dp(24), dp(4))
    val status = TextView(this)
    status.text = "Listening… speak now"
    status.textSize = 16f
    val level = LinearProgressIndicator(this)
    level.max = 100
    level.isIndeterminate = false
    level.setPadding(0, dp(16), 0, 0)
    val hint = TextView(this)
    hint.text = "English, Dutch or both. Stops when you pause."
    hint.textSize = 13f
    hint.setTextColor(Color.parseColor("#A9ABCC"))
    hint.setPadding(0, dp(12), 0, 0)
    box.addView(status); box.addView(level); box.addView(hint)
    val stop = java.util.concurrent.atomic.AtomicBoolean(false)
    val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle("🎤 $prompt")
        .setView(box)
        .setPositiveButton("Done", null)
        .setNegativeButton("Cancel") { _, _ -> cancelled.set(true); stop.set(true) }
        .setOnCancelListener { cancelled.set(true); stop.set(true) }
        .show()
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { stop.set(true) }
    val app = applicationContext
    val vocab = voiceVocabulary()
    Thread {
        val rate = 16000
        val samples = ArrayList<Short>(rate * 12)
        var rec: android.media.AudioRecord? = null
        try {
            val minBuf = android.media.AudioRecord.getMinBufferSize(rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
            @SuppressLint("MissingPermission")
            val r = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate))
            rec = r
            r.startRecording()
            val chunk = ShortArray(1600) // 100 ms
            var noise = 0.0
            var frames = 0
            var spoke = false
            var lastVoice = 0
            while (!stop.get()) {
                val n = r.read(chunk, 0, chunk.size)
                if (n <= 0) break
                var sum = 0.0
                for (i in 0 until n) { samples.add(chunk[i]); sum += chunk[i].toDouble() * chunk[i] }
                val rms = Math.sqrt(sum / n)
                frames++
                if (frames <= 3) noise = maxOf(noise, rms)
                val threshold = maxOf(400.0, noise * 2.5)
                if (frames > 3 && rms > threshold) { spoke = true; lastVoice = frames }
                val lvl = (rms / 40).toInt().coerceIn(0, 100)
                ui.post { level.setProgressCompat(lvl, true) }
                if (spoke && frames - lastVoice >= 12) break      // 1.2 s pause after speech
                if (!spoke && frames >= 70) break                  // nothing said in 7 s
                if (frames >= 150) break                           // 15 s max
            }
        } catch (e: Exception) {
        } finally {
            try { rec?.stop() } catch (_: Exception) {}
            rec?.release()
        }
        if (cancelled.get()) return@Thread
        ui.post { status.text = "Understanding…"; level.isIndeterminate = true; hint.text = "On your phone, nothing is sent anywhere." }
        val audio = FloatArray(samples.size) { samples[it] / 32768f }
        val text = if (audio.size < rate / 2) null else Whisper.transcribe(app, audio, vocab)
        ui.post {
            if (dialog.isShowing) dialog.dismiss()
            if (cancelled.get()) return@post
            if (text.isNullOrBlank()) toast("Didn't catch that. Try again, a bit closer to the phone.")
            else onText(text)
        }
    }.start()
}

internal fun MainActivity.renderVoiceInfo() {
    val info = findViewById<TextView>(R.id.voice_info) ?: return
    val btn = findViewById<MaterialButton>(R.id.voice_button) ?: return
    when {
        !Whisper.available() -> { info.text = "Not supported on this phone. Using the phone's own voice input."; btn.visibility = View.GONE }
        Whisper.hasModel(this) -> { info.text = "On. Understands English with Dutch place names, all on your phone."; btn.text = "Remove" }
        else -> { info.text = "Off. Free one-time ${Whisper.SIZE_MB} MB download (Wi-Fi). No account; your voice never leaves the phone."; btn.text = "Download" }
    }
}

internal fun MainActivity.toggleVoiceModel() {
    val info = findViewById<TextView>(R.id.voice_info)
    val btn = findViewById<MaterialButton>(R.id.voice_button)
    val app = applicationContext
    if (Whisper.hasModel(this)) {
        Whisper.remove(this)
        renderVoiceInfo()
        return
    }
    btn.isEnabled = false
    toast("Downloading smart voice (${Whisper.SIZE_MB} MB)…")
    Thread {
        val ok = Whisper.download(app) { pct -> ui.post { info.text = "Downloading smart voice… $pct%" } }
        if (ok) Whisper.warm(app)
        ui.post {
            btn.isEnabled = true
            renderVoiceInfo()
            toast(if (ok) "🎤 Smart voice is ready. Tap any mic." else "Download failed. Check your connection and try again.")
        }
    }.start()
}

internal fun MainActivity.googleListen(prompt: String, onText: (String) -> Unit) {
    val lang = voiceLang()
    val other = if (lang == "nl-NL") "en-GB" else "nl-NL"
    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        .putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(other))
        .putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true)
        .putExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", arrayListOf(lang, other))
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "$prompt  (${if (lang == "nl-NL") "NL" else "EN"} · long-press 🎤 to switch)")
    voiceTarget = onText
    try {
        voiceLauncher.launch(i)
    } catch (_: ActivityNotFoundException) {
        voiceTarget = null
        toast("Voice input isn't available on this phone")
    }
}
