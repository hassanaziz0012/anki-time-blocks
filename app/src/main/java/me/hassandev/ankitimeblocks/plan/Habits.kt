package me.hassandev.ankitimeblocks.plan

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import me.hassandev.ankitimeblocks.model.BlockResult
import me.hassandev.ankitimeblocks.model.BlockStatus
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Offer
import me.hassandev.ankitimeblocks.model.OfferKind
import me.hassandev.ankitimeblocks.model.Sample
import me.hassandev.ankitimeblocks.model.Session

/** What finished and missed blocks say about how the user studies. Pure, like [Planner]. */
object Habits {
    const val SHORTEST = 5
    const val LONGEST = 30
    private const val STEP = 5
    /** How many of the latest blocks count. */
    private const val LENGTH_BLOCKS = 6
    private const val FOLLOW_BLOCKS = 12

    /** The block length that suits the user, once three blocks could be measured. */
    fun suits(log: List<BlockResult>): Int? {
        val recent = log.filter { it.fade != null }.takeLast(LENGTH_BLOCKS)
        if (recent.size < 3) return null
        val usual = recent.map { it.spent }.average()
        val fades = recent.map { it.fade!! }.sorted()
        val fade = fades[fades.size / 2]
        val change = when {
            fade < 0.7 -> -STEP
            // Still fast at the end, and not because most blocks were cut short.
            fade > 0.95 && recent.count { it.spent >= it.planned } * 2 > recent.size -> STEP
            else -> 0
        }
        return ((usual / STEP).roundToInt() * STEP + change).coerceIn(SHORTEST, LONGEST)
    }

    /** The share of recent blocks that got done, once there are enough to tell. */
    fun followed(log: List<BlockResult>): Double? {
        val recent = log.takeLast(FOLLOW_BLOCKS)
        return if (recent.size < 6) null else recent.count { it.status == BlockStatus.Done } / recent.size.toDouble()
    }

    /** Minutes to add to each block, so that someone who misses many gets fewer and longer ones. */
    fun longer(log: List<BlockResult>): Int = followed(log).let { if (it == null || it >= 0.6) 0 else if (it >= 0.4) STEP else 2 * STEP }

    /**
     * The length for blocks on a day with [workMinutes] left, or null to stay with the usual rule. [base] is that
     * rule's length, to make longer for someone who misses so many blocks that nothing else is known.
     */
    fun length(log: List<BlockResult>, workMinutes: Double, base: Int?): Int? {
        val suits = suits(log) ?: base?.takeIf { longer(log) > 0 } ?: return null
        // A single block needn't be longer than the work.
        val work = ceil(workMinutes / STEP).toInt() * STEP
        return min(suits + longer(log), work).coerceIn(SHORTEST, LONGEST)
    }

    /** The least time before the next block after [streak] ignored or skipped ones in a row. */
    fun breather(streak: Int): Long = Planner.GAP * when { streak <= 1 -> 1; streak == 2 -> 2; streak == 3 -> 4; else -> 6 }

    /**
     * How well blocks go at each minute of the day, 1 being usual, or null until there are 20 blocks from 7
     * days. A missed block scores nothing and a done one its pace. Hours with little to go on stay near 1.
     */
    fun hours(log: List<BlockResult>): ((Int) -> Double)? {
        if (log.size < 20 || log.distinctBy { it.date }.size < 7) return null
        fun score(r: BlockResult) = if (r.status == BlockStatus.Done) r.pace else 0.0
        val usual = log.map(::score).average()
        if (usual <= 0) return null
        val weights = DoubleArray(24 * 60 / STEP) { slot ->
            var sum = 3 * usual
            var of = 3.0
            for (r in log) {
                val near = 1 - abs(r.minute - slot * STEP) / 90.0
                if (near > 0) { sum += near * score(r); of += near }
            }
            val share = sum / of / usual
            (share * share).coerceIn(0.3, 3.0)
        }
        return { minute -> weights[Math.floorMod(minute, 24 * 60) / STEP] }
    }

    /** The minute of the day that works best, among those with blocks to judge by. */
    fun bestTime(log: List<BlockResult>): Int? {
        val weight = hours(log) ?: return null
        return log.map { it.minute / 30 * 30 }.distinct().maxByOrNull(weight)?.takeIf { weight(it) > 1.1 }
    }

    /** Speed in the second half of a block compared to the first; 1 is no change. Null if there's too little to tell. */
    fun fade(samples: List<Sample>): Double? {
        val last = samples.lastOrNull() ?: return null
        if (samples.size < 4 || last.at < 5 * 60 || last.cards < 10) return null
        val first = workAt(samples, last.at / 2.0)
        return if (first <= 0) null else ((last.work - first) / first).coerceIn(0.0, 2.0)
    }

    /** What to suggest during a block, judged by the latest sample. Null when it's going as planned. */
    fun offer(session: Session, now: Long, left: Work?): Offer? {
        val last = session.samples.lastOrNull() ?: return null
        if (session.jumped || session.paused || last.cards == 0) return null
        if (left?.none == true) return Offer(OfferKind.Everything)
        val secondsLeft = (session.end - now) / 1000
        val early = secondsLeft >= 120
        // A little ahead is normal.
        if (early && secondsLeft * 5000 >= session.end - session.start && session.target in 1..last.cards) return Offer(OfferKind.Target)
        val from = max(0, last.at - RECENT)
        // Whoever stopped answering is away or thinking: leave them be.
        if (from == 0 || last.cards <= cardsAt(session.samples, from.toDouble())) return null
        val before = workAt(session.samples, from.toDouble()) / from
        val recent = (last.work - workAt(session.samples, from.toDouble())) / RECENT
        if (last.at >= 7 * 60 && recent < 0.5 * before) return if (early) Offer(OfferKind.Slowing) else null
        val rate = last.cards / last.at.toDouble()
        if (secondsLeft <= 180 && last.cards + rate * secondsLeft < 0.75 * session.target) {
            val missing = (session.target - last.cards) / rate - secondsLeft
            val more = (ceil(missing / 60 / STEP).toInt() * STEP).coerceIn(STEP, 2 * STEP)
            val room = LONGEST - ((session.end - session.start) / MINUTE).toInt()
            if (room >= STEP) return Offer(OfferKind.More, min(more, room / STEP * STEP))
        }
        return null
    }

    private fun workAt(samples: List<Sample>, at: Double) = between(samples, at) { it.work }
    private fun cardsAt(samples: List<Sample>, at: Double) = between(samples, at) { it.cards.toDouble() }

    /** The value at a moment between two samples. Every block starts from nothing. */
    private fun between(samples: List<Sample>, at: Double, value: (Sample) -> Double): Double {
        var before = Sample(0, 0, 0.0)
        for (s in samples) {
            if (s.at >= at && s.at > before.at) return value(before) + (value(s) - value(before)) * (at - before.at) / (s.at - before.at)
            before = s
        }
        return value(before)
    }

    /** The last three minutes, in seconds. */
    private const val RECENT = 180
}
