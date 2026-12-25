package me.hassandev.ankitimeblocks.system

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import me.hassandev.ankitimeblocks.app

/**
 * Starts a block and goes to AnkiDroid. Has no screen of its own. It exists because a notification can
 * open an activity, but can't have a receiver open one.
 */
class StartActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            // If a block is already running this only goes back to it, so leave AnkiDroid as it is.
            val started = app.engine.startBlock()
            val anki = app.ankiDroid.openIntent(sync = started && app.engine.state.value.settings.syncFirst)
            if (anki != null) startActivity(anki) else Toast.makeText(this@StartActivity, "AnkiDroid isn't installed", Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
