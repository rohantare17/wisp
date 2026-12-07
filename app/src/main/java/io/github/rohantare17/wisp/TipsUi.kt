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


internal fun MainActivity.photographSign(cb: (String?) -> Unit) {
    val dir = java.io.File(cacheDir, "signs").apply { mkdirs() }
    val f = java.io.File(dir, "sign.jpg")
    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
    signPhoto = uri; onSignText = cb
    try { signCamera.launch(uri) } catch (e: Exception) { onSignText = null; toast("No camera app found") }
}

/** "Something wrong? Add what you see": say it, type it or photograph the sign; confirm; saved on this phone. */
internal fun MainActivity.addTipDialog(lat: Double, lon: Double, placeName: String, onSaved: () -> Unit = {}) {
    val pad = dp(20)
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8), pad, 0) }
    box.addView(TextView(this).apply {
        text = "What do you know about parking here that the official data doesn't? E.g. \"customers park free for 2 hours\" or the text on the sign."
        setTextColor(MUTED); textSize = 13f
    })
    val edit = EditText(this).apply { hint = "Customers park free for 2 hours…"; minLines = 2; setText("") }
    box.addView(edit, lp(top = 8))
    val status = TextView(this).apply { setTextColor(MUTED); textSize = 12f }
    val row = LinearLayout(this)
    row.addView(pillButton("🎤 Say it", false, NEON, NEON) {
        listen("Tell me about parking here") { said -> edit.setText(listOf(edit.text.toString(), said).filter { it.isNotBlank() }.joinToString(" ")) }
    }, LinearLayout.LayoutParams(0, dp(44), 1f))
    row.addView(pillButton("📷 Photo of sign", false, CYAN, CYAN) {
        status.text = "Reading the sign…"
        photographSign { read ->
            if (read.isNullOrBlank()) status.text = "I couldn't read text on the photo. Type what the sign says instead."
            else { edit.setText(read.trim()); status.text = "Read from your photo (the photo itself isn't kept). Fix anything I misread." }
        }
    }, LinearLayout.LayoutParams(0, dp(44), 1f).also { it.marginStart = dp(8) })
    box.addView(row, lp(top = 8))
    box.addView(status, lp(top = 6))
    val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        .setTitle("Add what you see · $placeName")
        .setView(box)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Read it", null)
        .show()
    d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val txt = edit.text.toString().trim()
        if (txt.isEmpty()) { status.text = "Say, type or photograph something first."; return@setOnClickListener }
        val dr = SignReader.read(txt)
        val tip = Tip(System.currentTimeMillis().toString(36), lat, lon, placeName, dr.kind, dr.maxMin, dr.customersOnly,
            dr.days, dr.fromMin, dr.untilMin, dr.perHour, txt)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Is this right?")
            .setMessage("I read: ${tip.summary()}\n\nFor: $placeName (within about 60 m)\n\nIt's saved on this phone only and shown as \"your tip\", never as official data.")
            .setPositiveButton("✅ Save") { _, _ ->
                Tips.save(this, tip); d.dismiss()
                toast("Saved. I'll use it in every answer near here.")
                onSaved()
            }
            .setNegativeButton("✏️ Edit", null)
            .show()
    }
}
