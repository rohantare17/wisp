package io.github.rohantare17.wisp

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Saves any crash to a file so the next launch can show it. Also the Hilt root of the new app (docs/REVAMP.md). */
@dagger.hilt.android.HiltAndroidApp
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val info = "App ${BuildConfigInfo.version(this)} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n"
                File(filesDir, "crash.txt").writeText(info + Log.getStackTraceString(e))
            } catch (_: Exception) { }
            previous?.uncaughtException(t, e)
        }
    }
}

object BuildConfigInfo {
    fun version(a: Application): String = try {
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }
}

/** Plain launcher with no theme dependencies: shows the last crash if there was one, else opens the app. */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = if (File(filesDir, "crash.txt").exists()) CrashActivity::class.java else MainActivity::class.java
        startActivity(Intent(this, target).putExtras(intent?.extras ?: Bundle()))
        finish()
    }
}

class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = File(filesDir, "crash.txt")
        val text = if (file.exists()) file.readText() else "No crash saved."
        val pad = (16 * resources.displayMetrics.density).toInt()

        val title = TextView(this).apply {
            setText("The app crashed last time. Please screenshot this (or tap Copy) and send it to Claude.")
            textSize = 16f
            setPadding(pad, pad * 3, pad, pad)
        }
        val trace = TextView(this).apply {
            setText(text)
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(pad, 0, pad, pad)
        }
        val copy = Button(this).apply {
            setText("Copy error")
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", text))
                Toast.makeText(this@CrashActivity, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
        val open = Button(this).apply {
            setText("Clear and open app")
            setOnClickListener {
                file.delete()
                startActivity(Intent(this@CrashActivity, MainActivity::class.java))
                finish()
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title); addView(copy); addView(open); addView(trace)
        }
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
