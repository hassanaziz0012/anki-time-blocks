package me.hassandev.ankitimeblocks.model

import kotlinx.serialization.Serializable
import me.hassandev.ankitimeblocks.anki.Counts

/** How early the day's blocks should be over, as a share of the hours blocks may use. */
enum class Pace(val label: String, val share: Double) {
    Relaxed("Relaxed", 1.0),
    Steady("Steady", 7 / 12.0),
    Fast("Fast", 4 / 12.0),
}

enum class BlockLength(val label: String, val minutes: Int?) {
    Auto("Auto", null), Ten("10 min", 10), Twenty("20 min", 20)
}

/** A time of day with no blocks, in minutes since midnight. */
@Serializable
data class Quiet(val start: Int, val end: Int)

/** Seconds one card takes, repeats included. The starting values fit a typical collection; finished blocks correct them. */
@Serializable
data class Speed(val perReview: Double = 12.0, val perNew: Double = 30.0)

@Serializable
data class Settings(
    val newPerDay: Int = 20,
    val pace: Pace = Pace.Relaxed,
    val length: BlockLength = BlockLength.Auto,
    /** Minutes since midnight. */
    val dayStart: Int = 11 * 60,
    val dayEnd: Int = 23 * 60,
    val quiet: List<Quiet> = emptyList(),
    val speed: Speed = Speed(),
    val learnSpeed: Boolean = true,
    /** Ask AnkiDroid to sync when a block starts, so reviews done on a computer count. */
    val syncFirst: Boolean = true,
    /** Fit blocks to how the user studies: their length, number and times, and suggestions while one runs. */
    val adapt: Boolean = true,
    val autoUpdate: Boolean = true,
)

enum class BlockStatus {
    Planned,
    /** The notification is out. */
    Due,
    /** So is the one reminder. */
    Nudged,
    Running, Done, Missed, Skipped;

    val open get() = this == Planned || this == Due || this == Nudged
    val waiting get() = this == Due || this == Nudged
}

@Serializable
data class Block(
    val id: Int,
    val start: Long,
    val minutes: Int,
    val status: BlockStatus = BlockStatus.Planned,
    /** Cards cleared, once done. */
    val cards: Int = 0,
) {
    val end get() = start + minutes * MINUTE
}

/** One day's plan. [date] is an epoch day; Anki's day starts at 4:00. */
@Serializable
data class Day(
    val date: Long,
    val newTarget: Int,
    val pace: Pace,
    val blocks: List<Block> = emptyList(),
    val counts: Counts? = null,
    val countsAt: Long = 0,
    /** Minutes of work that found no room before the end of the day. */
    val leftover: Int = 0,
    /** The blocks run past the pace's finish time because they didn't fit before it. */
    val late: Boolean = false,
    val off: Boolean = false,
    val announced: Boolean = false,
) {
    val open get() = blocks.filter { it.status.open }
    val next get() = open.minByOrNull { it.start }
}

/** Where a running block stood [at] seconds in. [work] is its cards in seconds at the usual speed. */
@Serializable
data class Sample(val at: Int, val cards: Int, val work: Double)

enum class OfferKind {
    /** The cards this block was meant for are done. */
    Target,
    /** So are all of today's. */
    Everything,
    /** The last minutes went much slower than the ones before. */
    Slowing,
    /** Too few cards got done, and the time is almost up. */
    More,
}

/** A change to the running block that the user can accept with one tap. [minutes] is what [OfferKind.More] adds. */
@Serializable
data class Offer(val kind: OfferKind, val minutes: Int = 0)

@Serializable
data class Session(
    val blockId: Int,
    val start: Long,
    val end: Long,
    /** Where [Counts] stood when timing began. */
    val doneBefore: Int?,
    val introducedBefore: Int,
    val measuredFrom: Long,
    /** When to look for a jump caused by AnkiDroid syncing in reviews from a computer; 0 once looked. */
    val checkAt: Long,
    /** When the user paused; 0 while the timer runs. Resuming moves the times above along by the length of the pause. */
    val pausedAt: Long = 0,
    /** Cards the block should clear at the usual speed; 0 if unknown. */
    val target: Int = 0,
    /** When to look at the count again; 0 for never. */
    val sampleAt: Long = 0,
    val samples: List<Sample> = emptyList(),
    /** Cards came in faster than anyone answers them, so [samples] say nothing about the user. */
    val jumped: Boolean = false,
    val offer: Offer? = null,
    /** Each kind is offered once in a block. */
    val offered: List<OfferKind> = emptyList(),
) {
    val paused get() = pausedAt > 0

    /** Seconds on the timer. It stands still during a pause. */
    fun secondsLeft(now: Long): Int = ((end - (if (paused) pausedAt else now)).coerceAtLeast(0) + 999).div(1000).toInt()
}

@Serializable
data class DayRecord(val date: Long, val minutes: Int = 0, val cards: Int = 0, val blocks: Int = 0)

/** How one planned block went. */
@Serializable
data class BlockResult(
    val date: Long,
    /** When it started, in minutes since midnight. */
    val minute: Int,
    val planned: Int,
    val status: BlockStatus,
    val spent: Int = 0,
    /** Speed compared to what was expected; 1 is as expected. */
    val pace: Double = 1.0,
    /** Speed in the second half compared to the first, if it could be measured. */
    val fade: Double? = null,
)

@Serializable
data class AppState(
    val settings: Settings = Settings(),
    val setupDone: Boolean = false,
    val day: Day? = null,
    val session: Session? = null,
    val history: List<DayRecord> = emptyList(),
    val log: List<BlockResult> = emptyList(),
)

const val MINUTE = 60_000L
