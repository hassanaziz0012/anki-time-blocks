package me.hassandev.ankitimeblocks.plan

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import me.hassandev.ankitimeblocks.anki.Counts
import me.hassandev.ankitimeblocks.model.Block
import me.hassandev.ankitimeblocks.model.BlockLength
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Speed

data class Span(val start: Long, val end: Long) { val length get() = end - start }

/** What's left to do today. */
data class Work(val reviews: Int, val new: Int, val minutes: Double) {
    val none get() = reviews == 0 && new == 0
}

data class Spread(val starts: List<Long>, val minutes: Int, val leftover: Int, val late: Boolean)

/** Turns cards into minutes and minutes into blocks. No Android and no clock, so all of it is unit tested. */
object Planner {
    /** The least break between two blocks. */
    const val GAP = 10 * MINUTE
    private const val STEP = 5 * MINUTE
    /** The share of a block that may stay undone without adding another. */
    private const val SLACK = 0.15

    fun work(counts: Counts, newTarget: Int, speed: Speed): Work {
        val new = min(max(0, newTarget - counts.introducedToday), counts.new)
        return Work(counts.due, new, (counts.due * speed.perReview + new * speed.perNew) / 60)
    }

    /** With [BlockLength.Auto], short days get 10-minute blocks and longer ones 20. */
    fun blockMinutes(length: BlockLength, workMinutes: Double): Int = length.minutes ?: if (workMinutes <= 60) 10 else 20

    /** Rounds up, but doesn't add a block for the last couple of minutes. */
    fun blockCount(workMinutes: Double, blockMinutes: Int): Int =
        if (workMinutes <= 0) 0 else max(1, ceil(workMinutes / blockMinutes - SLACK).toInt())

    /** As many of [blocks] as the work needs, by the rule of [blockCount], or null if they aren't enough. */
    fun cover(blocks: List<Block>, workMinutes: Double): List<Block>? {
        var left = workMinutes
        if (left <= 0) return emptyList()
        blocks.forEachIndexed { i, block ->
            left -= block.minutes
            if (left <= SLACK * block.minutes) return blocks.take(i + 1)
        }
        return null
    }

    /** [from]..[to] minus the [quiet] times. */
    fun free(from: Long, to: Long, quiet: List<Span>): List<Span> {
        var at = from
        val out = mutableListOf<Span>()
        for (q in quiet.filter { it.length > 0 }.sortedBy { it.start }) {
            if (q.end <= at || q.start >= to) continue
            if (q.start > at) out += Span(at, q.start)
            at = max(at, q.end)
        }
        if (at < to) out += Span(at, to)
        return out
    }

    /**
     * Spreads [count] blocks evenly between [from] and [finish]. If they don't fit it uses the time up to
     * [dayEnd] as well, and if they still don't, as many as fit. The blocks come after [anchor], one that stays
     * where it is, and are spaced as if it were the first. With [weight], better times get more blocks.
     */
    fun spread(
        count: Int, minutes: Int, from: Long, finish: Long, dayEnd: Long, quiet: List<Span>,
        anchor: Span? = null, weight: ((Long) -> Double)? = null,
    ): Spread {
        if (count <= 0) return Spread(emptyList(), minutes, 0, false)
        val len = minutes * MINUTE
        val start = -Math.floorDiv(-(if (anchor == null) from else max(from, anchor.end + GAP)), STEP) * STEP
        val early = free(start, min(finish, dayEnd), quiet)
        val fits = latest(early, len, count).size == count
        val end = if (fits) min(finish, dayEnd) else dayEnd
        val spans = if (fits) early else free(start, dayEnd, quiet)
        val latest = latest(spans, len, count)
        val n = latest.size
        if (n == 0) return Spread(emptyList(), minutes, count * minutes, false)
        if (n == 1 && anchor == null && weight != null) {
            val best = spans.flatMap { s -> (s.start..s.end - len step STEP).toList() }.maxBy { weight(it + len / 2) }
            return Spread(listOf(best), minutes, (count - 1) * minutes, !fits)
        }
        val slices = free(anchor?.start ?: start, end, quiet).flatMap { s ->
            (s.start until s.end step STEP).map { Span(it, min(it + STEP, s.end)) }
        }
        val sizes = slices.map { it.length * (weight?.invoke(it.start) ?: 1.0) }
        val total = sizes.sum()
        val starts = mutableListOf<Long>()
        var slice = 0
        var passed = 0.0
        repeat(n) { k ->
            val share = when {
                anchor != null -> (k + 1.0) / (n + 1)
                // Evenly spaced blocks begin right away, but a bad hour needn't have one.
                weight != null -> (k + 0.5) / n
                else -> k / n.toDouble()
            }
            while (slice < slices.lastIndex && passed + sizes[slice] <= total * share + 1e-3) passed += sizes[slice++]
            val into = ((total * share - passed) / sizes[slice]).coerceIn(0.0, 1.0) * slices[slice].length
            val wanted = slices[slice].start + into.roundToLong() / STEP * STEP
            val soonest = starts.lastOrNull()?.let { it + len + GAP } ?: start
            starts += min(fit(spans, max(wanted, soonest), len) ?: latest[k], latest[k])
        }
        return Spread(starts, minutes, (count - n) * minutes, !fits)
    }

    /** The latest times that up to [count] blocks can start with a break between them, in order. */
    private fun latest(spans: List<Span>, len: Long, count: Int): List<Long> {
        val out = ArrayDeque<Long>()
        var limit = Long.MAX_VALUE
        for (span in spans.asReversed()) while (out.size < count) {
            val room = min(limit, span.end) - len - span.start
            if (room < 0) break
            out.addFirst(span.start + room / STEP * STEP)
            limit = out.first() - GAP
        }
        return out
    }

    /** The first start at or after [at] that leaves room for a block. */
    private fun fit(spans: List<Span>, at: Long, len: Long): Long? = spans.firstNotNullOfOrNull { s ->
        val start = s.start - Math.floorDiv(-max(0, at - s.start), STEP) * STEP
        start.takeIf { it + len <= s.end }
    }

    /** Moves the speed a quarter of the way towards what a block of [minutes] just showed. */
    fun learn(speed: Speed, reviews: Int, new: Int, minutes: Double): Speed {
        if (reviews + new < 5 || minutes < 3) return speed
        val expected = (reviews * speed.perReview + new * speed.perNew) / 60
        val factor = 1 + 0.25 * ((minutes / expected).coerceIn(0.4, 2.5) - 1)
        return Speed((speed.perReview * factor).coerceIn(3.0, 60.0), (speed.perNew * factor).coerceIn(5.0, 240.0))
    }
}
