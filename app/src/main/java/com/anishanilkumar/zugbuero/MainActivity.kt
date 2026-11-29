package com.anishanilkumar.zugbuero

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.Recorder
import com.anishanilkumar.zugbuero.ui.Place
import com.anishanilkumar.zugbuero.ui.Screens
import com.anishanilkumar.zugbuero.ui.ZugTheme

class MainActivity : ComponentActivity() {
    private val nav = Nav<Place>(Place.Find)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val store = (application as ZugApp).store
        if (!store.welcomed) nav.go(Place.Welcome)
        handle(intent)
        setContent {
            val online by Net.online.collectAsState()
            val n = remember { nav }
            BackHandler(enabled = !n.atRoot) { n.back() }
            ZugTheme(offline = !online) { Screens(store, n) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** From the ride's notification: open that ride. */
    private fun handle(intent: Intent?) {
        if (intent?.action == Recorder.ACTION_OPEN) intent.getStringExtra("ride")?.let { nav.go(Place.Ride(it)) }
    }
}
