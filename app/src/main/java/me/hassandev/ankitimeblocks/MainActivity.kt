package me.hassandev.ankitimeblocks

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import me.hassandev.ankitimeblocks.system.StartActivity
import me.hassandev.ankitimeblocks.ui.SettingsScreen
import me.hassandev.ankitimeblocks.ui.SetupScreen
import me.hassandev.ankitimeblocks.ui.TimeBlocksTheme
import me.hassandev.ankitimeblocks.ui.TodayScreen

class MainActivity : ComponentActivity() {
    /** Goes up on every return to the app, so screens re-read permissions they can't observe. */
    private var visits by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            TimeBlocksTheme {
                val state by app.engine.state.collectAsStateWithLifecycle()
                val update by app.updater.state.collectAsStateWithLifecycle()
                if (!state.setupDone) {
                    SetupScreen(visits, app.anki.access(), state.settings) { edit -> app.scope.launch { app.engine.finishSetup(edit) } }
                    return@TimeBlocksTheme
                }
                LaunchedEffect(Unit) { app.updater.checkOnOpen() }
                val nav = rememberNavController()
                fun run(block: suspend () -> Unit) { app.scope.launch { block() } }
                NavHost(nav, startDestination = "today") {
                    composable("today") {
                        TodayScreen(
                            state = state,
                            access = visits.let { app.anki.access() },
                            engine = app.engine,
                            onStart = { startActivity(Intent(this@MainActivity, StartActivity::class.java)) },
                            onOpenAnki = { app.ankiDroid.openIntent()?.let(::startActivity) },
                            onSync = { startActivity(Intent(this@MainActivity, StartActivity::class.java).putExtra(StartActivity.ONLY_SYNC, true)) },
                            onSettings = { nav.navigate("settings") { launchSingleTop = true } },
                            onRefresh = { run { app.engine.refresh() } },
                            run = ::run,
                        )
                    }
                    composable("settings") {
                        SettingsScreen(
                            visits, state.settings, update, app.updater.currentVersion,
                            canInstall = app.updater.canInstall,
                            onCheck = app.updater::checkNow,
                            onEdit = { edit -> run { app.engine.updateSettings(edit) } },
                            onBack = { nav.popBackStack("today", inclusive = false) },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        visits++
        app.scope.launch { app.engine.refresh() }
    }
}
