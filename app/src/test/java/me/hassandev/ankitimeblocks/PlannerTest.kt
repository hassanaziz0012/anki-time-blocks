package me.hassandev.ankitimeblocks

import me.hassandev.ankitimeblocks.anki.Counts
import me.hassandev.ankitimeblocks.model.BlockLength
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Speed
import me.hassandev.ankitimeblocks.plan.Planner
import me.hassandev.ankitimeblocks.plan.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private val hour = 60 * MINUTE

    @Test fun workCountsOnlyTheNewCardsStillWantedAndOffered() {
        val speed = Speed(perReview = 12.0, perNew = 30.0)
        assertEquals(94 * 0.2 + 15 * 0.5, Planner.work(Counts(18, 76, 54, 30, 5), 20, speed).minutes, 0.001)
        assertEquals(10, Planner.work(Counts(0, 0, 10), 20, speed).new)
        assertEquals(0, Planner.work(Counts(0, 0, 50, 40, 30), 20, speed).new)
    }

    @Test fun autoLengthAndCount() {
        assertEquals(10, Planner.blockMinutes(BlockLength.Auto, 60.0))
        assertEquals(20, Planner.blockMinutes(BlockLength.Auto, 61.0))
        assertEquals(10, Planner.blockMinutes(BlockLength.Ten, 200.0))
        assertEquals(0, Planner.blockCount(0.0, 10))
        assertEquals(1, Planner.blockCount(0.5, 10))
        assertEquals(3, Planner.blockCount(31.0, 10))
        assertEquals(4, Planner.blockCount(35.0, 10))
    }

    @Test fun spreadsEvenlyFromTheStart() {
        val s = Planner.spread(4, 20, 0, 12 * hour, 12 * hour, emptyList())
        assertEquals(listOf(0L, 3 * hour, 6 * hour, 9 * hour), s.starts)
        assertTrue(!s.late && s.leftover == 0)
    }

    @Test fun usesTheRestOfTheDayWhenTheFinishIsTooSoon() {
        val s = Planner.spread(4, 20, 0, hour, 12 * hour, emptyList())
        assertEquals(4, s.starts.size)
        assertTrue(s.late)
    }

    @Test fun reportsWhatDoesNotFit() {
        val s = Planner.spread(10, 20, 0, hour, hour, emptyList())
        assertEquals(2, s.starts.size)
        assertEquals(160, s.leftover)
    }

    /** Whatever the inputs: no overlaps, a break after every block, never in a quiet time or past the end. */
    @Test fun neverOverlapsAnything() {
        val random = java.util.Random(7)
        repeat(3000) {
            val from = random.nextInt(600) * MINUTE
            val end = from + random.nextInt(900) * MINUTE
            val finish = from + random.nextInt(900) * MINUTE
            val quiet = List(random.nextInt(4)) { val a = random.nextInt(1500) * MINUTE; Span(a, a + random.nextInt(180) * MINUTE) }
            val len = if (random.nextBoolean()) 10 else 20
            val count = random.nextInt(30)
            val anchor = if (random.nextInt(3) > 0) null else { val a = from + random.nextInt(300) * MINUTE; Span(a, a + 25 * MINUTE) }
            val weight: ((Long) -> Double)? = if (random.nextBoolean()) null else { t -> 0.3 + (t / hour * 7 % 10) / 4.0 }
            val s = Planner.spread(count, len, from, finish, end, quiet, anchor, weight)
            assertEquals(count * len, s.starts.size * len + s.leftover)
            s.starts.zipWithNext { a, b -> assertTrue("$a $b", b - a >= len * MINUTE + Planner.GAP) }
            if (anchor != null) assertTrue(s.starts.all { it >= anchor.end + Planner.GAP })
            for (a in s.starts) {
                val b = a + len * MINUTE
                assertTrue(a >= from && b <= end)
                assertTrue(quiet.none { it.start < b && it.end > a && it.length > 0 })
            }
        }
    }

    @Test fun anAnchorIsSpacedAsTheFirst() {
        val s = Planner.spread(3, 20, 0, 12 * hour, 12 * hour, emptyList(), anchor = Span(0, 10 * MINUTE))
        assertEquals(listOf(3 * hour, 6 * hour, 9 * hour), s.starts)
    }

    @Test fun oneBlockGoesToTheBestTime() {
        val s = Planner.spread(1, 20, 0, 12 * hour, 12 * hour, emptyList()) { if (it >= 8 * hour) 2.0 else 1.0 }
        assertTrue(s.starts.single() >= 7 * hour + 50 * MINUTE)
    }

    @Test fun learnsSlowlyAndIgnoresOddBlocks() {
        val s = Speed(12.0, 30.0)
        assertEquals(s, Planner.learn(s, 3, 0, 10.0))
        assertEquals(12.0, Planner.learn(s, 50, 0, 10.0).perReview, 0.001)
        assertEquals(15.0, Planner.learn(s, 25, 0, 10.0).perReview, 0.001)
        // A phone left lying around can't blow the estimate up.
        assertTrue(Planner.learn(s, 5, 0, 60.0).perReview < 17)
    }
}
