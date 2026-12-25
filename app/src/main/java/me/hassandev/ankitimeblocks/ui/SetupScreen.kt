package me.hassandev.ankitimeblocks.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import me.hassandev.ankitimeblocks.anki.AnkiAccess
import me.hassandev.ankitimeblocks.anki.AnkiDroid
import me.hassandev.ankitimeblocks.model.Pace
import me.hassandev.ankitimeblocks.model.Settings

private fun Context.appSettings() = startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))

/** Asks for [permission]. Android stops showing its prompt after two refusals; then the app's settings open. */
@Composable
private fun rememberAsk(permission: String, onAnswer: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !ActivityCompat.shouldShowRequestPermissionRationale(context as Activity, permission)) context.appSettings()
        onAnswer()
    }
    return { launcher.launch(permission) }
}

@Composable
private fun ankiRow(access: AnkiAccess, onAnswer: () -> Unit): RowSpec {
    val context = LocalContext.current
    val ask = rememberAsk(AnkiDroid.PERMISSION, onAnswer)
    return when (access) {
        AnkiAccess.Ready -> RowSpec("Read AnkiDroid", "Allowed", Icons.Outlined.Style, trailing = { Allowed() })
        AnkiAccess.NoPermission -> RowSpec("Read AnkiDroid", "Needed to count today's cards. Nothing in your collection is changed.", Icons.Outlined.Style, trailing = { Go() }, onClick = ask)
        AnkiAccess.NotInstalled -> RowSpec("Install AnkiDroid", "This app plans around the cards in it.", Icons.Outlined.Style, trailing = { Go() }) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=${AnkiDroid.PACKAGE}".toUri())) }
        }
    }
}

@Composable private fun Allowed() = Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
@Composable private fun Go() = Icon(Icons.AutoMirrored.Filled.ArrowForward, null)

/** Shown on the Today screen when access goes missing later. */
@Composable
fun AnkiAccessRow(access: AnkiAccess, onAnswer: () -> Unit) = Column(Modifier.padding(bottom = 8.dp)) { Rows(listOf(ankiRow(access, onAnswer))) }

fun Context.askToInstallUpdates() { runCatching { startActivity(Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } }

@Composable
fun notificationRow(visits: Int, onAnswer: () -> Unit): RowSpec {
    val context = LocalContext.current
    val ask = rememberAsk(Manifest.permission.POST_NOTIFICATIONS, onAnswer)
    val allowed = visits.let { context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
    return if (allowed) RowSpec("Send notifications", "Allowed", Icons.Outlined.Notifications, trailing = { Allowed() })
    else RowSpec("Send notifications", "Needed to tell you when a block starts and ends.", Icons.Outlined.Notifications, trailing = { Go() }, onClick = ask)
}

@Composable
fun SetupScreen(visits: Int, ankiAccess: AnkiAccess, start: Settings, onDone: ((Settings) -> Settings) -> Unit) {
    val context = LocalContext.current
    // Answers to permission prompts don't always bring a new visit.
    var answers by remember { mutableIntStateOf(0) }
    var newCards by rememberSaveable { mutableIntStateOf(start.newPerDay) }
    var pace by rememberSaveable { mutableStateOf(start.pace) }
    var from by rememberSaveable { mutableIntStateOf(start.dayStart) }
    var to by rememberSaveable { mutableIntStateOf(start.dayEnd) }
    val access = answers.let { ankiAccess }
    val notifications = notificationRow(visits + answers) { answers++ }
    val canInstall = visits.let { context.packageManager.canRequestPackageInstalls() }
    Scaffold(topBar = { LargeFlexibleTopAppBar(title = { Text("Set up your Anki day") }) }) { padding ->
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                SectionTitle("Allow")
                Rows(
                    listOf(
                        ankiRow(access) { answers++ },
                        notifications,
                        if (canInstall) RowSpec("Install updates", "Allowed", Icons.Outlined.SystemUpdate, trailing = { Allowed() })
                        else RowSpec("Install updates", "Optional. Lets the app keep itself up to date.", Icons.Outlined.SystemUpdate, trailing = { Go() }) { context.askToInstallUpdates() },
                    ),
                )
                if (access == AnkiAccess.Ready) {
                    SectionTitle("Do you also review on a computer?")
                    Rows(
                        listOf(
                            RowSpec(
                                "Turn on automatic sync in AnkiDroid", "It's in AnkiDroid's settings, under Sync. Starting a block then brings in what you did on the computer.",
                                Icons.Outlined.Sync, trailing = { Go() },
                            ) { AnkiDroid(context).openIntent(sync = false)?.let(context::startActivity) },
                        ),
                    )
                }
                SectionTitle("Every day")
                Rows(
                    listOf(
                        RowSpec("New cards", trailing = { Stepper(newCards, 0..500, 5, "new cards") { newCards = it } }),
                        *hoursRows(from, to, { from = it }, { to = it }).toTypedArray(),
                        RowSpec("Pace", paceText(pace), below = { Choice(Pace.entries, pace, { it.label }, Modifier.padding(top = 8.dp)) { pace = it } }),
                    ),
                )
                val height = ButtonDefaults.MediumContainerHeight
                Button(
                    onClick = { onDone { it.copy(newPerDay = newCards, pace = pace, dayStart = from, dayEnd = to) } },
                    enabled = access == AnkiAccess.Ready,
                    shapes = ButtonDefaults.shapesFor(height), contentPadding = ButtonDefaults.contentPaddingFor(height),
                    modifier = Modifier.padding(top = 24.dp).fillMaxWidth().heightIn(min = height),
                ) { Text("Plan my day", style = ButtonDefaults.textStyleFor(height)) }
            }
        }
    }
}

fun paceText(pace: Pace) = when (pace) {
    Pace.Relaxed -> "Blocks are spread over the whole day."
    Pace.Steady -> "Done a little past the middle of the day."
    Pace.Fast -> "Done in the first third of the day."
}
