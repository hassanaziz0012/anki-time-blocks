package me.hassandev.ankitimeblocks

import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import me.hassandev.ankitimeblocks.anki.AnkiAccess
import me.hassandev.ankitimeblocks.anki.AnkiSource
import me.hassandev.ankitimeblocks.anki.Counts
import me.hassandev.ankitimeblocks.model.*
import me.hassandev.ankitimeblocks.plan.Engine
import me.hassandev.ankitimeblocks.plan.Notices
import me.hassandev.ankitimeblocks.plan.Store
import me.hassandev.ankitimeblocks.plan.Work
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs whole days against a fake clock that jumps from alarm to alarm, like the phone does. */
class EngineTest {
    private val zone = ZoneId.of("Asia/Karachi")
    private fun time(h: Int, m: Int = 0, day: Int = 5) = LocalDateTime.of(2026, 1, day, h, m).atZone(zone).toInstant().toEpochMilli()

    private var clock = time(8)
    private var alarm: Long? = null
    private var counts: Counts? = Counts(learn = 0, review = 300, new = 50)
    private val log = mutableListOf<String>()

    private var saved = AppState()
    private val store = object : Store {
        override fun load() = saved
        override fun save(state: AppState) { saved = state }
    }
    private val anki = object : AnkiSource {
        override fun access() = AnkiAccess.Ready
        override suspend fun counts() = counts
    }
    private val notices = object : Notices {
        override fun dayPlanned(day: Day, work: Work) { log += "plan" }
        override fun blockDue(block: Block, reminder: Boolean, work: Work?) { log += if (reminder) "nudge" else "due" }
        override fun clearBlock() {}
        override fun running(session: Session) { log += if (session.paused) "paused" else "running" }
        override fun clearRunning() {}
        override fun blockDone(cards: Int?, day: Day, work: Work?) { log += "done $cards" }
    }
    private fun engine() = Engine(store, anki, notices, { alarm = it }, { clock }, { zone })
    private var e = engine()

    private val day get() = e.state.value.day!!

    /** Fires every alarm up to [end]. */
    private suspend fun runUntil(end: Long) {
        var fired = 0
        while (alarm != null && alarm!! <= end) {
            clock = alarm!!
            e.tick()
            assertTrue("alarm must move on", alarm!! > clock)
            assertTrue("too many alarms", ++fired < 500)
        }
        clock = end
    }

    /** Answers cards at 12 seconds each for the time since the block began. */
    private fun review(n: Int) { counts = counts!!.let { it.copy(review = maxOf(0, it.review - n), doneToday = it.doneToday + n) } }

    private fun setUp(edit: (Settings) -> Settings = { it }) = runBlocking { e.finishSetup(edit) }

    @Test fun plansBeforeTheDayStartsAndSaysSo() = runBlocking {
        setUp()
        // 300 × 12 s + 20 × 30 s = 70 minutes: four blocks of 20, since the last 10 minutes need one too.
        assertEquals(4, day.open.size)
        assertEquals(time(11), day.next!!.start)
        assertTrue(day.open.all { it.end <= time(23) })
        runUntil(time(10, 50))
        assertEquals(listOf("plan"), log)
    }

    @Test fun ignoredBlockIsNudgedThenItsWorkMovesOn() = runBlocking {
        setUp(); runUntil(time(11, 19))
        assertEquals(listOf("plan", "due", "nudge"), log)
        runUntil(time(11, 21))
        assertEquals(1, day.blocks.count { it.status == BlockStatus.Missed })
        assertEquals(4, day.open.size)
        assertTrue(day.next!!.start >= time(11, 30))
    }

    @Test fun ignoringEverythingEndsTheDayWithoutBlocksAfterHours() = runBlocking {
        setUp(); runUntil(time(23, 59))
        assertTrue(day.open.isEmpty())
        assertTrue(day.leftover > 0)
        assertTrue(day.blocks.all { it.end <= time(23) })
        runUntil(time(10, 50, day = 6))
        assertEquals(4, day.open.size)
        assertEquals(2, log.count { it == "plan" })
    }

    @Test fun aGoodDayFinishes() = runBlocking {
        setUp()
        var blocks = 0
        while (day.open.isNotEmpty() && blocks < 12) {
            runUntil(day.next!!.start)
            assertTrue(e.startBlock()); assertFalse(e.startBlock())
            val end = e.state.value.session!!.end
            clock += 50_000; review(4); e.tick()
            review(96); counts = counts!!.copy(new = 0)
            runUntil(end)
            blocks++
        }
        assertEquals(3, blocks)
        assertNull(e.state.value.session)
        assertEquals(DayRecord(day.date, 60, 300, 3), e.state.value.history.single())
        assertEquals(12.0, e.state.value.settings.speed.perReview, 1.0)
    }

    @Test fun reviewsFromTheComputerAreNotCreditedToTheBlock() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        clock += 10_000; review(150); runUntil(time(11, 1))
        review(80); runUntil(time(11, 20))
        assertTrue("done 80" in log)
    }

    @Test fun openingTheAppDoesNotMoveBlocks() = runBlocking {
        setUp(); runUntil(time(12, 30))
        val before = day.open
        repeat(5) { clock += MINUTE; e.refresh() }
        assertEquals(before, day.open)
        // Not even on a day that is too full, or when a few more cards turn up.
        counts = counts!!.copy(review = 5000); e.refresh()
        val next = day.next!!.start
        repeat(5) { clock += MINUTE; e.refresh() }
        assertEquals(next, day.next!!.start)
    }

    @Test fun reviewsDoneElsewhereRemoveBlocks() = runBlocking {
        setUp()
        val first = day.open.take(1)
        review(300); counts = counts!!.copy(new = 5); e.refresh()
        assertEquals(first, day.open)
        counts = Counts(0, 0, 0, 305, 5); runUntil(time(12))
        assertTrue(day.open.isEmpty())
        assertFalse("due" in log)
    }

    @Test fun paceMovesTheFinish() = runBlocking {
        setUp()
        e.adjustToday(pace = Pace.Fast)
        assertTrue(day.open.all { it.end <= time(15) })
        e.adjustToday(newTarget = 0)
        assertEquals(3, day.open.size)
    }

    @Test fun quietTimesStayFree() = runBlocking {
        setUp { it.copy(quiet = listOf(Quiet(13 * 60, 14 * 60), Quiet(22 * 60, 60))) }
        assertTrue(day.open.none { it.start < time(14) && it.end > time(13) || it.end > time(22) })
    }

    @Test fun snoozeAndSkip() = runBlocking {
        setUp(); runUntil(time(11)); e.snooze(15)
        assertEquals(time(11, 15), day.next!!.start)
        runUntil(time(11, 15)); e.skip()
        assertEquals(1, day.blocks.count { it.status == BlockStatus.Skipped })
        assertEquals(4, day.open.size)
    }

    @Test fun aRestartedPhoneCatchesUp() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        clock = time(15); e = engine(); e.tick()
        assertNull(e.state.value.session)
        assertEquals(20, day.blocks.first { it.status == BlockStatus.Done }.minutes)
        assertTrue(day.open.none { it.start < clock })
    }

    @Test fun anUpdatePutsNotificationsBack() = runBlocking {
        setUp(); runUntil(time(11, 5)); log.clear()
        e = engine(); e.restore(); assertEquals(listOf("due"), log)
        e.startBlock(); log.clear()
        e = engine(); e.restore(); assertEquals(listOf("running"), log)
    }

    @Test fun aPauseStopsTheTimer() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        runUntil(time(11, 5)); review(25); e.pause(); e.pause()
        assertEquals(15 * 60, e.state.value.session!!.secondsLeft(time(11, 9)))
        runUntil(time(11, 9)); e.resume(); e.resume()
        assertEquals(listOf("running", "paused", "running"), log.takeLast(3))
        assertEquals(time(11, 24), e.state.value.session!!.end)
        runUntil(time(11, 23)); assertNotNull(e.state.value.session)
        review(75); runUntil(time(11, 24))
        assertNull(e.state.value.session)
        val done = day.blocks.first { it.status == BlockStatus.Done }
        assertEquals(20, done.minutes); assertEquals(100, done.cards)
        // The pause doesn't make the user look slower.
        assertEquals(12.0, e.state.value.settings.speed.perReview, 0.1)
    }

    @Test fun pausingDuringTheSyncCheckPutsItOff() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        clock += 10_000; e.pause(); runUntil(time(11, 5)); e.resume()
        review(150); runUntil(time(11, 6))
        review(80); runUntil(time(11, 25))
        assertTrue("done 80" in log)
    }

    @Test fun aPausedBlockCanBeExtendedAndFinished() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        runUntil(time(11, 5)); e.pause()
        runUntil(time(11, 10)); e.extend(5)
        assertEquals(20 * 60, e.state.value.session!!.secondsLeft(clock))
        e.finishBlock()
        assertEquals(5, day.blocks.first { it.status == BlockStatus.Done }.minutes)
    }

    @Test fun aForgottenPauseEndsTheBlockAndTheDayGoesOn() = runBlocking {
        setUp(); runUntil(time(11)); e.startBlock()
        runUntil(time(11, 5)); review(25); e.pause()
        e = engine(); log.clear(); e.restore(); assertEquals(listOf("paused"), log)
        runUntil(time(11, 24)); assertNotNull(e.state.value.session)
        runUntil(time(11, 25)); assertNull(e.state.value.session)
        assertTrue("done 25" in log)
        assertEquals(5, day.blocks.first { it.status == BlockStatus.Done }.minutes)
        runUntil(day.next!!.start)
        assertEquals("due", log.last())
    }

    @Test fun dayOffAndBackOn() = runBlocking {
        setUp(); e.setDayOff(true)
        assertTrue(day.open.isEmpty())
        runUntil(time(12)); e.setDayOff(false)
        assertEquals(4, day.open.size)
    }

    @Test fun ankiDroidNotAnsweringKeepsThePlan() = runBlocking {
        setUp(); counts = null
        val before = day.open
        e.refresh(); assertEquals(before, day.open)
        runUntil(time(11)); assertTrue(e.startBlock()); runUntil(time(11, 20))
        assertTrue("done null" in log)
        assertNotNull(day.next)
    }

    @Test fun lateNightBelongsToTheDayBefore() {
        assertEquals(e.dateOf(time(22)), e.dateOf(time(1, 30, day = 6)))
        assertEquals(e.dateOf(time(22)) + 1, e.dateOf(time(5, 0, day = 6)))
    }
}
