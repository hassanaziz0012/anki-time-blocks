package me.hassandev.ankitimeblocks.plan

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import me.hassandev.ankitimeblocks.anki.Counts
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

    fun work(counts: Counts, newTarget: Int, speed: Speed): Work {
        val new = min(max(0, newTarget - counts.introducedToday), counts.new)
        return Work(counts.due, new, (counts.due * speed.perReview + new * speed.perNew) / 60)
    }

    /** With [BlockLength.Auto], short days get 10-minute blocks and longer ones 20. */
    fun blockMinutes(length: BlockLength, workMinutes: Double): Int = length.minutes ?: if (workMinutes <= 60) 10 else 20

    /** Rounds up, but doesn't add a block for the last couple of minutes. */
    fun blockCount(workMinutes: Double, blockMinutes: Int): Int =
        if (workMinutes <= 0) 0 else max(1, ceil(workMinutes / blockMinutes - 0.15).toInt())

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
     * [dayEnd] as well, and if they still don't, as many as fit.
     */
    fun spread(count: Int, minutes: Int, from: Long, finish: Long, dayEnd: Long, quiet: List<Span>): Spread {
        if (count <= 0) return Spread(emptyList(), minutes, 0, false)
        val len = minutes * MINUTE
        val start = -Math.floorDiv(-from, STEP) * STEP
        val early = free(start, min(finish, dayEnd), quiet)
        val fits = early.sumOf { capacity(it, len) } >= count
        val spans = if (fits) early else free(start, dayEnd, quiet)
        val n = min(count, spans.sumOf { capacity(it, len) })
        // Each block goes to the span where blocks are still furthest apart.
        val per = IntArray(spans.size)
        repeat(n) {
            val i = spans.indices.filter { per[it] < capacity(spans[it], len) }.maxBy { spans[it].length / (per[it] + 1) }
            per[i]++
        }
        val starts = spans.flatMapIndexed { i, s -> List(per[i]) { k -> s.start + s.length * k / per[i] / STEP * STEP } }
        return Spread(starts, minutes, (count - n) * minutes, !fits && n > 0)
    }

    private fun capacity(span: Span, len: Long): Int = when {
        span.length < len -> 0
        else -> max(1, (span.length / (len + GAP)).toInt())
    }

    /** Moves the speed a quarter of the way towards what a block of [minutes] just showed. */
    fun learn(speed: Speed, reviews: Int, new: Int, minutes: Double): Speed {
        if (reviews + new < 5 || minutes < 3) return speed
        val expected = (reviews * speed.perReview + new * speed.perNew) / 60
        val factor = 1 + 0.25 * ((minutes / expected).coerceIn(0.4, 2.5) - 1)
        return Speed((speed.perReview * factor).coerceIn(3.0, 60.0), (speed.perNew * factor).coerceIn(5.0, 240.0))
    }
}
