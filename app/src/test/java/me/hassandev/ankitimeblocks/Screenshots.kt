package me.hassandev.ankitimeblocks

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import me.hassandev.ankitimeblocks.anki.AnkiAccess
import me.hassandev.ankitimeblocks.anki.AnkiSource
import me.hassandev.ankitimeblocks.anki.Counts
import me.hassandev.ankitimeblocks.model.*
import me.hassandev.ankitimeblocks.plan.Engine
import me.hassandev.ankitimeblocks.plan.Notices
import me.hassandev.ankitimeblocks.plan.Store
import me.hassandev.ankitimeblocks.plan.Work
import me.hassandev.ankitimeblocks.ui.SettingsScreen
import me.hassandev.ankitimeblocks.ui.SetupScreen
import me.hassandev.ankitimeblocks.ui.TimeBlocksTheme
import me.hassandev.ankitimeblocks.ui.TodayScreen
import me.hassandev.ankitimeblocks.update.UpdateState
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Saves a PNG of each screen in each state. Skipped unless SHOTS is set to a folder: use scripts/screenshots.sh. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h1500dp-xhdpi")
class Screenshots {
    @get:Rule val compose = createComposeRule()

    private val engine = Engine(
        object : Store { override fun load() = AppState(); override fun save(state: AppState) {} },
        object : AnkiSource { override fun access() = AnkiAccess.Ready; override suspend fun counts(): Counts? = null },
        object : Notices {
            override fun dayPlanned(day: Day, work: Work) {}
            override fun blockDue(block: Block, reminder: Boolean, work: Work?) {}
            override fun clearBlock() {}
            override fun running(session: Session) {}
            override fun clearRunning() {}
            override fun offer(offer: Offer) {}
            override fun clearOffer() {}
            override fun blockDone(cards: Int?, day: Day, work: Work?) {}
        },
        {},
    )
    private val now = System.currentTimeMillis()
    private val today = engine.dateOf(now)
    private fun block(id: Int, offset: Long, minutes: Int = 20, status: BlockStatus = BlockStatus.Planned, cards: Int = 0) = Block(id, now + offset * MINUTE, minutes, status, cards)
    private val counts = Counts(18, 176, 54, 96, 5)
    private val history = listOf(DayRecord(today - 5, 60, 280, 3), DayRecord(today - 4, 40, 190, 2), DayRecord(today - 2, 80, 410, 4), DayRecord(today - 1, 20, 95, 1), DayRecord(today, 20, 96, 1))
    private val done = block(1, -150, status = BlockStatus.Done, cards = 96)
    private val missed = block(2, -80, status = BlockStatus.Missed)
    private fun state(blocks: List<Block>, counts: Counts = this.counts, session: Session? = null, late: Boolean = false) =
        AppState(setupDone = true, day = Day(today, 20, Pace.Relaxed, blocks, counts, now, late = late), history = history, session = session)

    private val learned = List(24) { BlockResult(today - it / 3, if (it % 3 == 0) 1140 else 660, 15, if (it % 3 == 1) BlockStatus.Missed else BlockStatus.Done, 15, if (it % 3 == 0) 1.3 else 0.8, if (it % 3 == 1) null else 0.9) }

    private fun save(name: String, content: @Composable () -> Unit) {
        val dir = System.getenv("SHOTS")
        assumeTrue("only for scripts/screenshots.sh", !dir.isNullOrEmpty())
        compose.mainClock.autoAdvance = false
        compose.setContent { TimeBlocksTheme { content() } }
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage(File(dir, "$name.png"), RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun today(name: String, state: AppState, access: AnkiAccess = AnkiAccess.Ready) =
        save(name) { TodayScreen(state, access, engine, {}, {}, {}, {}, {}, {}) }

    @Test fun next() = today("next", state(listOf(done, missed, block(3, 25), block(4, 110), block(5, 200))))
    @Test @Config(qualifiers = "+night") fun nextDark() = today("next-dark", state(listOf(done, missed, block(3, 25), block(4, 110), block(5, 200))))
    @Test fun waiting() = today("waiting", state(listOf(done, block(3, -2, status = BlockStatus.Due), block(4, 110)), late = true))
    @Test @Config(qualifiers = "+night") fun runningDark() = today("running-dark", state(listOf(done, block(3, -7, status = BlockStatus.Running), block(4, 110)), session = Session(3, now - 7 * MINUTE, now + 13 * MINUTE, 0, 0, now, 0)))
    @Test fun offerMore() = today("offer-more", state(listOf(done, block(3, -17, status = BlockStatus.Running), block(4, 110)), session = Session(3, now - 17 * MINUTE, now + 3 * MINUTE, 0, 0, now, 0, offer = Offer(OfferKind.More, 5))))
    @Test @Config(qualifiers = "+w320dp-night", fontScale = 1.5f) fun offerFinishNarrow() = today("offer-finish-narrow", state(listOf(done, block(3, -12, status = BlockStatus.Running), block(4, 110)), session = Session(3, now - 12 * MINUTE, now + 8 * MINUTE, 0, 0, now, 0, offer = Offer(OfferKind.Slowing))))
    @Test fun paused() = today("paused", state(listOf(done, block(3, -7, status = BlockStatus.Running), block(4, 110)), session = Session(3, now - 7 * MINUTE, now + 13 * MINUTE, 0, 0, now, 0, pausedAt = now - MINUTE)))
    @Test @Config(qualifiers = "+w320dp", fontScale = 1.5f) fun pausedNarrow() = today("paused-narrow", state(listOf(done, block(3, -7, status = BlockStatus.Running), block(4, 110)), session = Session(3, now - 7 * MINUTE, now + 13 * MINUTE, 0, 0, now, 0, pausedAt = now - MINUTE)))
    @Test fun finished() = today("done", state(listOf(done), Counts(0, 0, 34, 290, 20)))
    @Test fun noAccess() = today("no-access", AppState(setupDone = true, day = Day(today, 20, Pace.Relaxed)), AnkiAccess.NoPermission)
    @Test fun setup() = save("setup") { SetupScreen(1, AnkiAccess.NoPermission, Settings()) {} }
    @Test fun setupReady() = save("setup-ready") { SetupScreen(1, AnkiAccess.Ready, Settings()) {} }
    @Test fun settings() = save("settings") { SettingsScreen(1, Settings(quiet = listOf(Quiet(780, 840))), learned, UpdateState.Downloading("0.2.0", 0.4f), "0.1.0", false, {}, {}, {}) }
    @Test @Config(qualifiers = "+w320dp", fontScale = 1.5f) fun narrowLargeText() = today("next-narrow", state(listOf(done, block(3, 25))))
}
