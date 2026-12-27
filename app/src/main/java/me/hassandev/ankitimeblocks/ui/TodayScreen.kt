package me.hassandev.ankitimeblocks.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import me.hassandev.ankitimeblocks.anki.AnkiAccess
import me.hassandev.ankitimeblocks.model.AppState
import me.hassandev.ankitimeblocks.model.Block
import me.hassandev.ankitimeblocks.model.BlockStatus
import me.hassandev.ankitimeblocks.model.Day
import me.hassandev.ankitimeblocks.model.DayRecord
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Pace
import me.hassandev.ankitimeblocks.model.Session
import me.hassandev.ankitimeblocks.plan.Engine
import me.hassandev.ankitimeblocks.plan.Work
import me.hassandev.ankitimeblocks.system.button
import me.hassandev.ankitimeblocks.system.clock
import me.hassandev.ankitimeblocks.system.plural
import me.hassandev.ankitimeblocks.system.text
import me.hassandev.ankitimeblocks.system.timer

@Composable
fun TodayScreen(
    state: AppState,
    access: AnkiAccess,
    engine: Engine,
    onStart: () -> Unit,
    onOpenAnki: () -> Unit,
    onSync: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    run: (suspend () -> Unit) -> Unit,
) {
    val day = state.day
    val work = engine.work(state, day)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Today") },
                actions = {
                    IconButton(onClick = onSync) { Icon(Icons.Outlined.Sync, "Open AnkiDroid to sync") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                if (access != AnkiAccess.Ready) AnkiAccessRow(access, onRefresh)
                Hero(state, day, work, onStart, onOpenAnki, run, engine)
                if (day != null && work != null && !day.off) {
                    if (!work.none) Facts(work)
                    Adjust(state, day, engine, run)
                }
                if (day != null && day.blocks.isNotEmpty()) Blocks(day, state.session?.paused == true) { run { engine.skip(it) } }
                if (state.history.isNotEmpty()) Week(state.history, engine.dateOf(System.currentTimeMillis()))
                if (day != null && (day.off || day.open.isNotEmpty())) TextButton(onClick = { run { engine.setDayOff(!day.off) } }, Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp)) {
                    Text(if (day.off) "Bring today back" else "Take today off")
                }
            }
        }
    }
}

private enum class Scene { Running, Waiting, Next, Done, Over, Off, Unknown }

/** The one thing to look at: the timer, or when the next block is. */
@Composable
private fun Hero(state: AppState, day: Day?, work: Work?, onStart: () -> Unit, onOpenAnki: () -> Unit, run: (suspend () -> Unit) -> Unit, engine: Engine) {
    val context = LocalContext.current
    val scene = when {
        state.session != null -> Scene.Running
        day == null || work == null -> Scene.Unknown
        day.off -> Scene.Off
        day.open.any { it.status.waiting } -> Scene.Waiting
        day.next != null -> Scene.Next
        work.none -> Scene.Done
        else -> Scene.Over
    }
    val colors = MaterialTheme.colorScheme
    val container = when (scene) { Scene.Waiting -> colors.tertiaryContainer; Scene.Off, Scene.Over, Scene.Unknown -> colors.surfaceContainerHigh; else -> colors.primaryContainer }
    val content = when (scene) { Scene.Waiting -> colors.onTertiaryContainer; Scene.Off, Scene.Over, Scene.Unknown -> colors.onSurface; else -> colors.onPrimaryContainer }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLargeIncreased, color = container, contentColor = content) {
        AnimatedContent(scene, label = "hero") { now ->
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (now) {
                    Scene.Running -> state.session?.let {
                        Timer(
                            it, onOpenAnki, onPause = { run { engine.pause() } }, onResume = { run { engine.resume() } },
                            onMore = { run { engine.extend(5) } }, onFinish = { run { engine.finishBlock() } }, onAccept = { run { engine.acceptOffer() } },
                        )
                    }
                    Scene.Waiting, Scene.Next -> {
                        val block = day?.next ?: return@Column
                        Text(if (now == Scene.Waiting) "Time for Anki" else "Next block", style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(
                            if (now == Scene.Waiting) "${block.minutes} min" else context.clock(block.start),
                            style = MaterialTheme.typography.displayLargeEmphasized, textAlign = TextAlign.Center,
                        )
                        Text(
                            if (now == Scene.Waiting) "Planned for ${context.clock(block.start)}" else "${block.minutes} minutes",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        BigButton(if (now == Scene.Waiting) "Start" else "Start now", onStart)
                        if (now == Scene.Waiting) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { run { engine.snooze(15) } }, colors = ButtonDefaults.textButtonColors(contentColor = content)) { Text("In 15 min") }
                            TextButton(onClick = { run { engine.skip() } }, colors = ButtonDefaults.textButtonColors(contentColor = content)) { Text("Skip") }
                        }
                    }
                    Scene.Done -> {
                        Box(Modifier.size(96.dp).background(colors.primary, MaterialShapes.Cookie9Sided.toShape()), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Check, null, Modifier.size(48.dp), tint = colors.onPrimary)
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("Done for today", style = MaterialTheme.typography.headlineMediumEmphasized)
                        state.history.firstOrNull { it.date == day?.date }?.let {
                            Text("${plural(it.cards, "card")} in ${plural(it.minutes, "minute")}", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Scene.Over -> {
                        Text("No more blocks today", style = MaterialTheme.typography.headlineSmallEmphasized)
                        Text("The hours for blocks are over. What's left moves to tomorrow.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                        BigButton("Do a block anyway", onStart)
                    }
                    Scene.Off -> {
                        Text("Day off", style = MaterialTheme.typography.headlineSmallEmphasized)
                        Text("No blocks or notifications until tomorrow.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    }
                    Scene.Unknown -> {
                        Text("Waiting for AnkiDroid", style = MaterialTheme.typography.headlineSmallEmphasized)
                        Text("Your plan appears once AnkiDroid shares today's cards.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun BigButton(label: String, onClick: () -> Unit) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick, modifier = Modifier.padding(top = 24.dp).fillMaxWidth().heightIn(min = height),
        shapes = ButtonDefaults.shapesFor(height), contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) {
        Icon(Icons.Filled.PlayArrow, null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
        Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(height)))
        Text(label, style = ButtonDefaults.textStyleFor(height))
    }
}

@Composable
private fun Timer(session: Session, onOpenAnki: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onMore: () -> Unit, onFinish: () -> Unit, onAccept: () -> Unit) {
    var clock by remember(session) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session) { while (!session.paused) { clock = System.currentTimeMillis(); delay(1000 - clock % 1000) } }
    val now = if (session.paused) session.pausedAt else clock
    val total = (session.end - session.start).toFloat()
    val colors = MaterialTheme.colorScheme
    Box(contentAlignment = Alignment.Center) {
        CircularWavyProgressIndicator(
            progress = { ((now - session.start) / total).coerceIn(0f, 1f) },
            modifier = Modifier.size(232.dp).semantics { contentDescription = "Time in this block" },
            color = colors.primary, trackColor = colors.surfaceContainerLowest,
            // The wave lies flat during a pause.
            amplitude = { if (session.paused) 0f else WavyProgressIndicatorDefaults.indicatorAmplitude(it) },
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(timer(session.secondsLeft(now)), style = MaterialTheme.typography.displayLargeEmphasized)
            Text(if (session.paused) "paused" else "left", style = MaterialTheme.typography.titleMedium)
        }
    }
    session.offer?.let { offer ->
        Surface(Modifier.padding(top = 24.dp).fillMaxWidth(), shape = MaterialTheme.shapes.largeIncreased, color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${offer.text}.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Button(
                    onAccept, modifier = Modifier.padding(top = 8.dp), shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.tertiary, contentColor = colors.onTertiary),
                ) { Text(offer.button) }
            }
        }
    }
    if (session.paused) BigButton("Resume in AnkiDroid") { onResume(); onOpenAnki() } else BigButton("Open AnkiDroid", onOpenAnki)
    Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(if (session.paused) onResume else onPause, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) { Text(if (session.paused) "Resume" else "Pause") }
        FilledTonalButton(onFinish, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) { Text("Finish") }
    }
    TextButton(onMore, colors = ButtonDefaults.textButtonColors(contentColor = colors.onPrimaryContainer)) { Text("5 min more") }
}

@Composable
private fun Facts(work: Work) = Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Fact("${work.reviews}", if (work.reviews == 1) "review" else "reviews", Modifier.weight(1f))
    Fact("${work.new}", if (work.new == 1) "new card" else "new cards", Modifier.weight(1f))
    Fact(if (work.none) "0" else "${max(1, work.minutes.roundToInt())}", "minutes", Modifier.weight(1f))
}

@Composable
private fun Fact(value: String, label: String, modifier: Modifier) = Surface(modifier.fillMaxHeight(), shape = MaterialTheme.shapes.largeIncreased, color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.padding(horizontal = 4.dp, vertical = 16.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMediumEmphasized)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Adjust(state: AppState, day: Day, engine: Engine, run: (suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    val counts = day.counts
    val missing = if (counts == null) 0 else day.newTarget - counts.introducedToday - counts.new
    val finish = context.clock(engine.finishTime(state.settings, day.date, day.pace))
    SectionTitle("Just for today")
    Rows(
        listOfNotNull(
            RowSpec(
                "New cards",
                if (missing > 0) "AnkiDroid only offers ${counts!!.new + counts.introducedToday} today. Raise its daily limit to get more." else null,
                trailing = { Stepper(day.newTarget, 0..500, 5, "new cards") { run { engine.adjustToday(newTarget = it) } } },
            ),
            if (day.open.isEmpty() && day.leftover == 0) null else RowSpec(
                when {
                    day.leftover > 0 -> "${day.leftover} minutes don't fit today"
                    day.late && day.open.isNotEmpty() -> "Too much to finish by $finish, so blocks run later"
                    else -> "Finish by $finish"
                },
                below = { Choice(Pace.entries, day.pace, { it.label }, Modifier.padding(top = 8.dp)) { run { engine.adjustToday(pace = it) } } },
            ),
        ),
    )
}

@Composable
private fun Blocks(day: Day, paused: Boolean, onSkip: (Int) -> Unit) {
    val context = LocalContext.current
    SectionTitle("Blocks")
    Rows(
        day.blocks.map { block ->
            RowSpec(
                title = context.clock(block.start),
                text = blockText(block, paused),
                icon = when (block.status) {
                    BlockStatus.Done -> Icons.Filled.CheckCircle
                    BlockStatus.Running -> if (paused) Icons.Filled.Pause else Icons.Filled.PlayArrow
                    BlockStatus.Due, BlockStatus.Nudged -> Icons.Filled.NotificationsActive
                    BlockStatus.Missed, BlockStatus.Skipped -> Icons.Outlined.RemoveCircleOutline
                    BlockStatus.Planned -> Icons.Outlined.Schedule
                },
                trailing = if (!block.status.open) null else {
                    { IconButton(onClick = { onSkip(block.id) }) { Icon(Icons.Filled.Close, "Skip the ${context.clock(block.start)} block") } }
                },
            )
        },
    )
}

private fun blockText(block: Block, paused: Boolean): String = when (block.status) {
    BlockStatus.Done -> listOfNotNull("${block.minutes} min", plural(block.cards, "card").takeIf { block.cards > 0 }).joinToString(", ")
    BlockStatus.Running -> if (paused) "Paused" else "Running now"
    BlockStatus.Due, BlockStatus.Nudged -> "${block.minutes} min, waiting for you"
    BlockStatus.Missed -> "Missed, moved to later"
    BlockStatus.Skipped -> "Skipped, moved to later"
    BlockStatus.Planned -> "${block.minutes} min"
}

@Composable
private fun Week(history: List<DayRecord>, today: Long) {
    val days = (today - 6..today).map { d -> history.firstOrNull { it.date == d } ?: DayRecord(d) }
    val most = max(1, days.maxOf { it.minutes })
    SectionTitle("Last 7 days")
    Surface(shape = MaterialTheme.shapes.largeIncreased, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("${plural(days.sumOf { it.minutes }, "minute")}, ${plural(days.sumOf { it.cards }, "card")}", style = MaterialTheme.typography.titleMediumEmphasized)
            Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEach { d ->
                    val name = LocalDate.ofEpochDay(d.date).dayOfWeek
                    Column(
                        Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${name.getDisplayName(TextStyle.FULL, Locale.getDefault())}: ${plural(d.minutes, "minute")}" },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.height(72.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                            val color = if (d.minutes == 0) MaterialTheme.colorScheme.outlineVariant else if (d.date == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                            Box(Modifier.fillMaxWidth().then(if (d.minutes == 0) Modifier.height(4.dp) else Modifier.fillMaxHeight(max(0.12f, d.minutes / most.toFloat()))).background(color, MaterialTheme.shapes.small))
                        }
                        Text(name.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
