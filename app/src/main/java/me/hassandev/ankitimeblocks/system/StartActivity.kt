package me.hassandev.ankitimeblocks.system

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import me.hassandev.ankitimeblocks.app

/**
 * Starts a block and goes to AnkiDroid, or with [ONLY_SYNC] just has AnkiDroid sync. Has no screen of its
 * own. Notifications can only open activities, not have a receiver open one, which is why it exists.
 */
class StartActivity : ComponentActivity() {
    private var syncing = false
    private var paused = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncing = savedInstanceState?.getBoolean("syncing") ?: false
        if (savedInstanceState != null) return
        val onlySync = intent.getBooleanExtra(ONLY_SYNC, false)
        lifecycleScope.launch {
            if (!onlySync) app.engine.startBlock()
            if ((onlySync || app.engine.state.value.settings.syncFirst) && shouldSync()) sync() else next()
        }
    }

    private fun sync() {
        syncing = true
        prefs().edit { putLong(SYNCED_AT, System.currentTimeMillis()) }
        // AnkiDroid shows its deck list, starts the sync, and closes the list again: that brings us to onResume.
        if (runCatching { startActivity(app.ankiDroid.syncIntent()) }.isFailure) next()
    }

    override fun onPause() { super.onPause(); paused = true }

    override fun onResume() {
        super.onResume()
        if (syncing && paused) next()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("syncing", syncing)
    }

    private fun next() {
        syncing = false
        if (!intent.getBooleanExtra(ONLY_SYNC, false)) {
            val anki = app.ankiDroid.openIntent()
            if (anki != null) startActivity(anki) else Toast.makeText(this, "AnkiDroid isn't installed", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    /** AnkiDroid turns down a sync within two minutes of the last with a notification, so don't ask. */
    private fun shouldSync(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java)
        val online = manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        return online && System.currentTimeMillis() - prefs().getLong(SYNCED_AT, 0) > 3 * 60_000
    }

    private fun prefs() = getSharedPreferences("sync", Context.MODE_PRIVATE)

    companion object {
        const val ONLY_SYNC = "only_sync"
        private const val SYNCED_AT = "synced_at"
    }
}
