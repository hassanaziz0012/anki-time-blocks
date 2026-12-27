package me.hassandev.ankitimeblocks.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import me.hassandev.ankitimeblocks.model.BlockLength
import me.hassandev.ankitimeblocks.model.BlockResult
import me.hassandev.ankitimeblocks.model.Pace
import me.hassandev.ankitimeblocks.model.Quiet
import me.hassandev.ankitimeblocks.model.Settings
import me.hassandev.ankitimeblocks.model.Speed
import me.hassandev.ankitimeblocks.plan.Habits
import me.hassandev.ankitimeblocks.update.UpdateState

/** The first and last time blocks may use, kept at least an hour apart. Midnight is a valid end. */
@Composable
fun hoursRows(from: Int, to: Int, onFrom: (Int) -> Unit, onTo: (Int) -> Unit): List<RowSpec> {
    var picking by remember { mutableStateOf<String?>(null) }
    when (picking) {
        "from" -> TimeDialog("First block no earlier than", from, { picking = null }) { onFrom(it); if (to - it < 60) onTo(minOf(it + 60, 24 * 60)) }
        "to" -> TimeDialog("Last block ends by", to, { picking = null }) { val end = if (it == 0) 24 * 60 else it; onTo(end); if (end - from < 60) onFrom(maxOf(end - 60, 0)) }
    }
    return listOf(
        RowSpec("First block no earlier than", trailing = { Value(timeOfDay(from)) }) { picking = "from" },
        RowSpec("Last block ends by", trailing = { Value(timeOfDay(to)) }) { picking = "to" },
    )
}

@Composable private fun Value(text: String) = Text(text, style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.primary)

@Composable
fun SettingsScreen(
    visits: Int,
    settings: Settings,
    log: List<BlockResult>,
    update: UpdateState,
    version: String,
    canInstall: Boolean,
    onCheck: () -> Unit,
    onEdit: ((Settings) -> Settings) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var quietFrom by remember { mutableStateOf<Int?>(null) }
    var addingQuiet by remember { mutableStateOf(false) }
    var answers by remember { mutableIntStateOf(0) }

    if (addingQuiet) {
        val start = quietFrom
        if (start == null) TimeDialog("Quiet from", 13 * 60, { if (quietFrom == null) addingQuiet = false }) { quietFrom = it }
        else TimeDialog("Quiet until", start + 30, { quietFrom = null; addingQuiet = false }) { end ->
            if (end != start) onEdit { it.copy(quiet = (it.quiet + Quiet(start, end)).distinct().sortedBy { q -> q.start }) }
        }
    }

    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Settings") }, scrollBehavior = scroll,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                val notifications = notificationRow(visits + answers) { answers++ }
                if (notifications.onClick != null) Rows(listOf(notifications))
                SectionTitle("Every day")
                Rows(
                    listOf(
                        RowSpec("New cards", trailing = { Stepper(settings.newPerDay, 0..500, 5, "new cards") { n -> onEdit { it.copy(newPerDay = n) } } }),
                        RowSpec("Pace", paceText(settings.pace), below = {
                            Choice(Pace.entries, settings.pace, { it.label }, Modifier.padding(top = 8.dp)) { p -> onEdit { it.copy(pace = p) } }
                        }),
                        RowSpec("Block length", if (settings.adapt) "Auto picks ${Habits.SHORTEST} to ${Habits.LONGEST} minutes to suit you." else "Auto uses 20 minutes on days with over an hour of cards, else 10.", below = {
                            Choice(BlockLength.entries, settings.length, { it.label }, Modifier.padding(top = 8.dp)) { l -> onEdit { it.copy(length = l) } }
                        }),
                    ),
                )

                SectionTitle("Adapt to me")
                Rows(
                    listOf(
                        RowSpec("Fit blocks to how I study", "Learns your best block length, number and times, and suggests changes during a block.", checked = settings.adapt) { onEdit { it.copy(adapt = !it.adapt) } },
                    ) + if (settings.adapt) learned(log, settings.length) else emptyList(),
                )

                SectionTitle("Hours")
                Rows(
                    hoursRows(settings.dayStart, settings.dayEnd, { m -> onEdit { it.copy(dayStart = m) } }, { m -> onEdit { it.copy(dayEnd = m) } }) +
                        settings.quiet.map { q ->
                            RowSpec("Quiet ${timeOfDay(q.start)} to ${timeOfDay(q.end)}", trailing = {
                                IconButton(onClick = { onEdit { it.copy(quiet = it.quiet - q) } }) { Icon(Icons.Filled.Close, "Remove this quiet time") }
                            })
                        } +
                        RowSpec("Add a quiet time", "No blocks then, for meals, prayers or work.", trailing = { Icon(Icons.Filled.Add, null) }) { quietFrom = null; addingQuiet = true },
                )

                SectionTitle("Your speed")
                Rows(
                    listOf(
                        RowSpec("Learn from my blocks", "Adjusts the times below after each block.", checked = settings.learnSpeed) { onEdit { it.copy(learnSpeed = !it.learnSpeed) } },
                        RowSpec("Seconds per review", trailing = {
                            Stepper(settings.speed.perReview.roundToInt(), 3..60, 1, "seconds per review") { n -> onEdit { it.copy(speed = Speed(n.toDouble(), it.speed.perNew)) } }
                        }),
                        RowSpec("Seconds per new card", "All its repeats that day together.", trailing = {
                            Stepper(settings.speed.perNew.roundToInt(), 5..240, 5, "seconds per new card") { n -> onEdit { it.copy(speed = Speed(it.speed.perReview, n.toDouble())) } }
                        }),
                    ),
                )

                SectionTitle("AnkiDroid")
                Rows(
                    listOf(
                        RowSpec("Sync when a block starts", "Brings in reviews you did on a computer. Needs automatic sync to be on in AnkiDroid's settings.", checked = settings.syncFirst) { onEdit { it.copy(syncFirst = !it.syncFirst) } },
                    ),
                )

                SectionTitle("Updates")
                Rows(
                    listOfNotNull(
                        RowSpec("Check for updates", updateText(update, version), below = {
                            if (update is UpdateState.Checking || update is UpdateState.Installing || update is UpdateState.Downloading && update.progress == null) LinearWavyProgressIndicator(Modifier.padding(top = 8.dp).fillMaxWidth())
                            else if (update is UpdateState.Downloading) LinearWavyProgressIndicator({ update.progress ?: 0f }, Modifier.padding(top = 8.dp).fillMaxWidth())
                        }) {
                            when {
                                !canInstall -> context.askToInstallUpdates()
                                update is UpdateState.NeedsConfirm -> runCatching { context.startActivity(update.confirm) }.onFailure { onCheck() }
                                else -> onCheck()
                            }
                        },
                        RowSpec("Install updates automatically", "Looks for a new version every few hours.", checked = settings.autoUpdate) { onEdit { it.copy(autoUpdate = !it.autoUpdate) } },
                        if (canInstall) null else RowSpec("Allow installing updates", "Android needs your permission before the app can update itself.") { context.askToInstallUpdates() },
                    ),
                )
            }
        }
    }
}

/** What the app has worked out so far, or what it is waiting for. */
@Composable
private fun learned(log: List<BlockResult>, length: BlockLength): List<RowSpec> {
    val suits = Habits.suits(log)
    val best = Habits.bestTime(log)
    val followed = Habits.followed(log)
    return listOfNotNull(
        if (length != BlockLength.Auto) null
        else if (suits == null) RowSpec("Block length", "Still learning. Needs three full blocks.")
        else RowSpec("Block length", if (Habits.longer(log) > 0) "Longer for now, because you've missed many blocks." else "What suits you best.", trailing = { Value("${minOf(suits + Habits.longer(log), Habits.LONGEST)} min") }),
        when {
            best != null -> RowSpec("Best time", "More blocks go around here.", trailing = { Value(timeOfDay(best)) })
            Habits.hours(log) != null -> RowSpec("Best time", "No time of day stands out.")
            else -> RowSpec("Best time", "Still learning. Needs 20 blocks over 7 days.")
        },
        followed?.let { RowSpec("Recent blocks done", trailing = { Value("${(it * 100).roundToInt()}%") }) },
    )
}

private fun updateText(state: UpdateState, version: String) = when (state) {
    UpdateState.Idle -> "Version $version"
    UpdateState.Checking -> "Version $version. Checking GitHub…"
    UpdateState.UpToDate -> "Version $version is the newest"
    is UpdateState.Downloading -> "Downloading version ${state.version}"
    is UpdateState.Installing -> "Installing version ${state.version}"
    is UpdateState.NeedsConfirm -> "Version ${state.version} is ready. Tap to install."
    is UpdateState.Failed -> state.message
}
