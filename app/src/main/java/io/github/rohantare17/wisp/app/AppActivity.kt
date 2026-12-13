package io.github.rohantare17.wisp.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.rohantare17.wisp.MainActivity
import io.github.rohantare17.wisp.app.navigation.AppNav
import io.github.rohantare17.wisp.app.navigation.Tab
import io.github.rohantare17.wisp.app.ui.theme.WispTheme

/** The new app (docs/REVAMP.md): one activity, Compose all the way down. Opened from Settings → "Try the new app". */
@AndroidEntryPoint
class AppActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WispTheme {
                AppNav(openOldApp = { startActivity(Intent(this, MainActivity::class.java)); finish() },
                    startTab = Tab.entries.firstOrNull { it.name.equals(intent.getStringExtra(EXTRA_TAB), ignoreCase = true) })
            }
        }
    }

    companion object {
        /** A tab to open on (a [Tab] name), for notifications. */
        const val EXTRA_TAB = "tab"
    }
}
