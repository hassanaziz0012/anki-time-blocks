package me.hassandev.ankitimeblocks.plan

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.hassandev.ankitimeblocks.anki.AnkiSource
import me.hassandev.ankitimeblocks.anki.Counts
import me.hassandev.ankitimeblocks.model.AppState
import me.hassandev.ankitimeblocks.model.Block
import me.hassandev.ankitimeblocks.model.BlockLength
import me.hassandev.ankitimeblocks.model.BlockResult
import me.hassandev.ankitimeblocks.model.BlockStatus
import me.hassandev.ankitimeblocks.model.Day
import me.hassandev.ankitimeblocks.model.DayRecord
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Offer
import me.hassandev.ankitimeblocks.model.OfferKind
import me.hassandev.ankitimeblocks.model.Pace
import me.hassandev.ankitimeblocks.model.Sample
import me.hassandev.ankitimeblocks.model.Session
import me.hassandev.ankitimeblocks.model.Settings

/** What the engine tells the user. */
interface Notices {
    fun dayPlanned(day: Day, work: Work)
    fun blockDue(block: Block, reminder: Boolean, work: Work?)
    fun clearBlock()
    /** The timer started, changed, or was paused or resumed. */
    fun running(session: Session)
    fun clearRunning()
    /** A change to the running block to accept or ignore. */
    fun offer(offer: Offer)
    fun clearOffer()
    fun blockDone(cards: Int?, day: Day, work: Work?)
}

interface Store {
    fun load(): AppState
    fun save(state: AppState)
}

/**
 * Runs the day. All of it hangs off [tick]: it brings the state up to date with the clock, then sets one
 * alarm for the next moment something is due. Ticking twice, late or after a reboot does no harm.
 */
class Engine(
    private val store: Store,
    private val anki: AnkiSource,
    private val notices: Notices,
    private val setAlarm: (Long?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(store.load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private suspend fun change(block: suspend (AppState) -> AppState) = mutex.withLock {
        val next = block(_state.value)
        if (next != _state.value) {
            store.save(next)
            _state.value = next
        }
        setAlarm(nextAlarm(next, now()))
    }

    /** From an alarm, or after the phone restarts or changes its clock. */
    suspend fun tick() = change { advance(it) }

    /** After a restart or an app update, which clear notifications: puts back the ones still in force. */
    suspend fun restore() = change { s ->
        val up = advance(s)
        up.session?.let { notices.running(it) }
        if (up.session == null && up == s) up.day?.open?.firstOrNull { it.status.waiting }?.let { notices.blockDue(it, it.status == BlockStatus.Nudged, work(up, up.day)) }
        up
    }

    /** The app came to the front or AnkiDroid may have changed: recount, and plan today if nobody has. */
    suspend fun refresh() = change { s ->
        if (!s.setupDone) return@change s
        val today = dateOf(now())
        val planned = if (s.session == null && s.day?.date != today) s.copy(day = newDay(s, today).copy(announced = now() >= planTime(s.settings, today))) else s
        val up = advance(planned)
        if (up.session == null) replan(up, spreadAgain = false) else up
    }

    suspend fun finishSetup(edit: (Settings) -> Settings) {
        change { it.copy(settings = edit(it.settings), setupDone = true) }
        refresh()
    }

    /** Changes the defaults. Blocks still to come today move when the change affects them. */
    suspend fun updateSettings(edit: (Settings) -> Settings) = change { s ->
        val new = edit(s.settings)
        val old = s.settings
        val moved = new.dayStart != old.dayStart || new.dayEnd != old.dayEnd || new.quiet != old.quiet || new.length != old.length || new.pace != old.pace || new.adapt != old.adapt
        val day = s.day?.let {
            it.copy(
                newTarget = if (new.newPerDay != old.newPerDay) new.newPerDay else it.newTarget,
                pace = if (new.pace != old.pace) new.pace else it.pace,
            )
        }
        val next = s.copy(settings = new, day = day)
        if (s.setupDone && (moved || new.newPerDay != old.newPerDay || new.speed != old.speed)) replan(next, spreadAgain = moved, recount = false) else next
    }

    /** Today only. */
    suspend fun adjustToday(newTarget: Int? = null, pace: Pace? = null) = change { s ->
        val day = s.day ?: return@change s
        val next = day.copy(newTarget = newTarget ?: day.newTarget, pace = pace ?: day.pace)
        replan(s.copy(day = next), spreadAgain = pace != null && pace != day.pace, recount = false)
    }

    suspend fun setDayOff(off: Boolean) = change { s ->
        val day = s.day ?: return@change s
        if (off) notices.clearBlock()
        replan(s.copy(day = day.copy(off = off)), spreadAgain = true)
    }

    /** Starts the waiting block, else the next one, else an extra one. Returns false when a block is already running. */
    suspend fun startBlock(): Boolean {
        var started = false
        change { s0 ->
            val t = now()
            val s = if (s0.day?.date != dateOf(t) && s0.session == null) s0.copy(day = newDay(s0, dateOf(t))) else s0
            if (s.session != null) return@change s
            val day = s.day!!
            val counts = anki.counts()
            val block = day.next?.copy(start = t, status = BlockStatus.Running)
                ?: Block(newId(day), t, s.settings.length.minutes ?: 10, BlockStatus.Running)
            val work = counts?.let { Planner.work(it, day.newTarget, s.settings.speed) }?.takeIf { !it.none }
            val session = Session(
                blockId = block.id, start = t, end = t + block.minutes * MINUTE,
                doneBefore = counts?.doneToday, introducedBefore = counts?.introducedToday ?: 0,
                measuredFrom = t, checkAt = t + SYNC_CHECK,
                target = work?.let { (block.minutes * (it.reviews + it.new) / it.minutes).roundToInt() } ?: 0,
                sampleAt = if (counts == null) 0 else t + MINUTE,
            )
            notices.clearBlock()
            notices.running(session)
            started = true
            s.copy(day = day.copy(blocks = (day.blocks.filter { it.id != block.id } + block).sortedBy { it.start }).counted(counts, t), session = session)
        }
        return started
    }

    suspend fun extend(minutes: Int) = change { s -> s.session?.let { s.copy(session = longer(it, minutes, moreCards = true)) } ?: s }

    /** Does what the offer on the running block says. */
    suspend fun acceptOffer() = change { s ->
        val session = s.session ?: return@change s
        val offer = session.offer ?: return@change s
        when {
            offer.kind == OfferKind.More -> s.copy(session = longer(session, offer.minutes, moreCards = false))
            else -> endSession(s, tell = false)
        }
    }

    private fun longer(old: Session, minutes: Int, moreCards: Boolean): Session {
        val end = (if (old.paused) old.end else max(old.end, now())) + minutes * MINUTE
        val target = if (moreCards) (old.target * (end - old.start) / (old.end - old.start).toDouble()).roundToInt() else old.target
        notices.clearOffer()
        return old.copy(end = end, target = target, offer = null).also(notices::running)
    }

    /** Stops the timer until [resume], for at most [PAUSE_LIMIT]. */
    suspend fun pause() = change { s ->
        val old = s.session ?: return@change s
        val t = now()
        if (old.paused) return@change s
        // Time ran out just before the tap.
        if (t >= old.end) return@change advance(s)
        val session = old.copy(pausedAt = t)
        notices.running(session)
        s.copy(session = session)
    }

    suspend fun resume() = change { s ->
        val old = s.session?.takeIf { it.paused } ?: return@change s
        val away = max(0, now() - old.pausedAt)
        val session = old.copy(
            start = old.start + away, end = old.end + away, measuredFrom = old.measuredFrom + away,
            checkAt = if (old.checkAt > 0) old.checkAt + away else 0, pausedAt = 0,
            sampleAt = if (old.sampleAt > 0) old.sampleAt + away else 0,
        )
        notices.running(session)
        s.copy(session = session)
    }

    /** The user ended the block before its time was up. */
    suspend fun finishBlock() = change { s -> if (s.session == null) s else endSession(s, tell = false) }

    suspend fun snooze(minutes: Int) = change { s ->
        val day = s.day ?: return@change s
        val block = day.open.firstOrNull { it.status.waiting } ?: return@change s
        notices.clearBlock()
        val later = block.copy(start = now() + minutes * MINUTE, status = BlockStatus.Planned)
        // Later blocks that would now touch this one move along with the rest.
        val clash = day.open.any { it.id != block.id && it.start < later.end + Planner.GAP }
        val next = s.copy(day = day.with(later))
        if (clash) replan(next, spreadAgain = true, delay = minutes * MINUTE) else next
    }

    /** Drops a block; its cards move to later. Its time stays clear for the rest of the day. */
    suspend fun skip(id: Int? = null) = change { s ->
        val day = s.day ?: return@change s
        val block = day.open.firstOrNull { if (id != null) it.id == id else it.status.waiting } ?: return@change s
        if (block.status.waiting) notices.clearBlock()
        val next = s.copy(day = day.with(block.copy(status = BlockStatus.Skipped)))
        val after = block.end + Planner.GAP
        if (block.status.waiting) replan(next.logged(result(day, block, BlockStatus.Skipped)), spreadAgain = true, after = after)
        // Dropping one ahead of time is planning, not a habit, and no reason to move the next one.
        else replan(next, spreadAgain = false, after = after)
    }

    // ---- The clock ----

    private suspend fun advance(start: AppState): AppState {
        if (!start.setupDone) return start
        var s = start
        val t = now()

        s.session?.let { session ->
            if (session.paused) {
                // A forgotten pause would hold up the rest of the day.
                if (t >= session.pausedAt + PAUSE_LIMIT) s = endSession(s, tell = true)
            } else if (t >= session.end) s = endSession(s, tell = true)
            else if (session.checkAt in 1..t) s = s.copy(session = checkForSync(session))
            else if (session.sampleAt in 1..t) s = s.copy(session = sample(s, session))
        }
        if (s.session != null) return s

        val today = dateOf(t)
        if (s.day?.date != today && t >= planTime(s.settings, today)) {
            notices.clearBlock()
            s = replan(s.copy(day = newDay(s, today)), spreadAgain = true)
        }
        s.day?.takeIf { it.date == today && !it.announced && t >= planTime(s.settings, today) }?.let { day ->
            // Nobody needs a morning plan in the evening.
            if (t < at(today, s.settings.dayStart) + 60 * MINUTE && day.counts != null && !day.off) notices.dayPlanned(day, work(s, day)!!)
            s = s.copy(day = day.copy(announced = true))
        }

        val day = s.day ?: return s
        val late = day.open.filter { t >= it.start + MISS_AFTER }
        if (late.isNotEmpty()) {
            notices.clearBlock()
            val missed = day.copy(blocks = day.blocks.map { if (it in late) it.copy(status = BlockStatus.Missed) else it })
            s = late.fold(s.copy(day = missed)) { a, block -> a.logged(result(day, block, BlockStatus.Missed)) }
            if (day.date == today) s = replan(s, spreadAgain = true)
        }
        val due = s.day!!.open.firstOrNull { t >= it.start }
        if (due != null) {
            if (due.status == BlockStatus.Planned) {
                // The cards may have been done elsewhere since the plan was made.
                s = replan(s.copy(day = s.day!!.with(due.copy(status = BlockStatus.Due))), spreadAgain = false)
                val still = s.day!!.open.firstOrNull { it.id == due.id }
                if (still != null) notices.blockDue(still, reminder = false, work = work(s, s.day!!))
            } else if (due.status == BlockStatus.Due && t >= due.start + NUDGE_AFTER) {
                notices.blockDue(due, reminder = true, work = work(s, s.day!!))
                s = s.copy(day = s.day!!.with(due.copy(status = BlockStatus.Nudged)))
            }
        }
        return s
    }

    private suspend fun checkForSync(session: Session): Session {
        val counts = anki.counts()
        val before = session.doneBefore
        if (counts == null || (before != null && counts.doneToday - before <= SYNC_JUMP)) return session.copy(checkAt = 0)
        return session.copy(doneBefore = counts.doneToday, introducedBefore = counts.introducedToday, measuredFrom = now(), checkAt = 0, sampleAt = now() + MINUTE, samples = emptyList())
    }

    /** Looks at how the running block is going, and offers a change if it isn't going as planned. */
    private suspend fun sample(s: AppState, old: Session): Session {
        val t = now()
        val counts = anki.counts()
        val before = old.doneBefore
        if (counts == null || before == null) return old.copy(sampleAt = t + MINUTE)
        val sample = measure(s, old, counts, t)
        val last = old.samples.lastOrNull()
        val session = old.copy(
            sampleAt = t + MINUTE, samples = old.samples + sample,
            jumped = old.jumped || jumped(last, sample),
        )
        if (!s.settings.adapt || session.offer != null) return session
        val offer = Habits.offer(session, t, s.day?.let { Planner.work(counts, it.newTarget, s.settings.speed) })?.takeIf { it.kind !in session.offered } ?: return session
        notices.offer(offer)
        return session.copy(offer = offer, offered = session.offered + offer.kind)
    }

    private fun measure(s: AppState, session: Session, counts: Counts, t: Long): Sample {
        val cards = max(0, counts.doneToday - (session.doneBefore ?: counts.doneToday))
        val new = (counts.introducedToday - session.introducedBefore).coerceIn(0, cards)
        return Sample(((t - session.measuredFrom) / 1000).toInt(), cards, (cards - new) * s.settings.speed.perReview + new * s.settings.speed.perNew)
    }

    private fun jumped(last: Sample?, next: Sample): Boolean {
        val minutes = max(1.0, (next.at - (last?.at ?: 0)) / 60.0)
        return next.cards - (last?.cards ?: 0) > MOST_PER_MINUTE * minutes
    }

    private suspend fun endSession(s: AppState, tell: Boolean): AppState {
        val session = s.session!!
        val t = if (session.paused) session.pausedAt else min(now(), session.end)
        val counts = anki.counts()
        val cards = if (counts != null && session.doneBefore != null) max(0, counts.doneToday - session.doneBefore) else null
        val minutes = ((t - session.start) / MINUTE.toDouble())
        val end = counts?.takeIf { cards != null }?.let { measure(s, session, it, t) }
        val steady = end != null && !session.jumped && !jumped(session.samples.lastOrNull(), end)
        // A block cut short because its cards were done says nothing about how long the user can go on.
        val enough = session.offered.any { it == OfferKind.Target || it == OfferKind.Everything }
        var settings = s.settings
        if (cards != null && settings.learnSpeed) {
            val new = (counts!!.introducedToday - session.introducedBefore).coerceIn(0, cards)
            settings = settings.copy(speed = Planner.learn(settings.speed, cards - new, new, (t - session.measuredFrom) / MINUTE.toDouble()))
        }
        val day = s.day!!
        val block = day.blocks.first { it.id == session.blockId }
        val done = block.copy(status = BlockStatus.Done, minutes = max(1, minutes.roundToInt()), cards = cards ?: 0)
        val result = result(day, block, BlockStatus.Done).copy(
            spent = done.minutes,
            pace = if (end != null && steady && end.at >= 3 * 60) (end.work / end.at).coerceIn(0.5, 1.5) else 1.0,
            fade = if (end != null && steady && !enough) Habits.fade(session.samples.filter { it.at < end.at } + end) else null,
        )
        val old = s.history.firstOrNull { it.date == day.date } ?: DayRecord(day.date)
        val record = old.copy(minutes = old.minutes + done.minutes, cards = old.cards + done.cards, blocks = old.blocks + 1)
        val next = replan(
            s.copy(
                settings = settings, session = null, day = day.with(done).counted(counts, now()),
                history = (s.history.filter { it.date != day.date } + record).sortedBy { it.date }.takeLast(KEEP_DAYS),
            ).logged(result),
            // Blocks that the running one caught up with need a new time.
            spreadAgain = day.open.any { it.start < now() + Planner.GAP },
            recount = false, adapt = settings.adapt,
        )
        notices.clearOffer()
        notices.clearRunning()
        if (tell) notices.blockDone(cards, next.day!!, work(next, next.day))
        return next
    }

    // ---- The plan ----

    private fun newDay(s: AppState, date: Long) = Day(date, s.settings.newPerDay, s.settings.pace)

    /**
     * Fits the open blocks to the cards left. They keep their times unless [spreadAgain], or more are needed.
     * With [adapt] they also take on the length that suits the user. Without [spreadAgain], the next one never moves.
     * If none is left to come, the first new one waits until [after], as long as no work is lost by it.
     * Times the user skipped stay free.
     */
    private suspend fun replan(s: AppState, spreadAgain: Boolean, recount: Boolean = true, delay: Long = 0, adapt: Boolean = false, after: Long = 0): AppState {
        val t = now()
        val day = (s.day ?: return s).let { if (recount) it.counted(anki.counts(), t) else it }
        val done = day.blocks.filter { !it.status.open }
        val work = work(s, day)
        if (day.off || work == null || work.none) {
            if (day.open.any { it.status.waiting }) notices.clearBlock()
            return s.copy(day = day.copy(blocks = done, leftover = 0, late = false))
        }
        // A block the user has already been told about stays where it is.
        val waiting = day.open.filter { it.status.waiting }
        val open = (day.open - waiting.toSet()).sortedBy { it.start }
        val left = work.minutes - waiting.sumOf { it.minutes }
        // Auto's length holds until a full respread, so times don't jump when the total crosses an hour.
        val held = open.lastOrNull()?.minutes?.takeIf { !spreadAgain }
        val suits = if (held == null || adapt) suits(s, work, fresh = held == null) else null
        val length = suits ?: held ?: Planner.blockMinutes(s.settings.length, work.minutes)
        val enough = Planner.cover(open, left)
        val fitting = !adapt || open.drop(1).all { it.minutes == length }
        if (!spreadAgain && fitting && enough != null && (day.leftover == 0 || enough.size == open.size)) {
            return s.copy(day = day.copy(blocks = done + waiting + enough, leftover = 0))
        }
        val next = open.firstOrNull()?.takeIf { !spreadAgain && it.start > t && left > 0 }
        val need = if (next != null && Planner.cover(listOf(next), left) != null) 0 else Planner.blockCount(left - (next?.minutes ?: 0), length)
        val date = day.date
        val dayStart = at(date, s.settings.dayStart)
        val dayEnd = at(date, s.settings.dayEnd)
        val justActive = done.any { it.status == BlockStatus.Done || it.status == BlockStatus.Missed || it.status == BlockStatus.Skipped } || waiting.isNotEmpty()
        val soonest = max(t + max(delay, if (justActive) Planner.GAP else MINUTE), (waiting.maxOfOrNull { it.end + Planner.GAP } ?: 0))
        val from = max(dayStart, soonest)
        val quiet = s.settings.quiet.flatMap { q ->
            if (q.end > q.start) listOf(Span(at(date, q.start), at(date, q.end)))
            else listOf(Span(at(date, 0), at(date, q.end)), Span(at(date, q.start), at(date, 24 * 60)))
        } + done.filter { it.status == BlockStatus.Skipped }.map { Span(it.start, it.end + Planner.GAP) }
        val hours = if (s.settings.adapt) Habits.hours(s.log) else null
        fun place(from: Long) = Planner.spread(
            need, length, from, finishTime(s.settings, date, day.pace), dayEnd, quiet,
            anchor = next?.let { Span(it.start, it.end) }, weight = hours?.let { h -> { time: Long -> h(minuteOf(time)) } },
        )
        val begin = if (next == null && after > from && place(after).leftover <= place(from).leftover) after else from
        var spread = place(begin)
        // After a few ignored blocks, wait longer before the next, as long as the work still fits.
        val streak = done.sortedBy { it.start }.takeLastWhile { it.status != BlockStatus.Done }.size
        if (s.settings.adapt && next == null && streak > 1) {
            val calm = place(max(begin, t + Habits.breather(streak)))
            if (calm.leftover <= spread.leftover && (spread.late || !calm.late)) spread = calm
        }
        val first = newId(day)
        val fresh = spread.starts.mapIndexed { i, start -> Block(first + i, start, length) }
        return s.copy(day = day.copy(blocks = (done + waiting + listOfNotNull(next) + fresh).sortedBy { it.start }, leftover = spread.leftover, late = spread.late))
    }

    /** The length learned from finished blocks, when the user leaves it to the app. */
    private fun suits(s: AppState, work: Work, fresh: Boolean): Int? =
        if (!s.settings.adapt || s.settings.length != BlockLength.Auto) null
        else Habits.length(s.log, work.minutes, if (fresh) Planner.blockMinutes(BlockLength.Auto, work.minutes) else null)

    private fun minuteOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone()).let { it.hour * 60 + it.minute }

    private fun result(day: Day, block: Block, status: BlockStatus) = BlockResult(day.date, minuteOf(block.start), block.minutes, status)

    private fun AppState.logged(result: BlockResult) = copy(log = (log + result).takeLast(KEEP_BLOCKS))

    fun work(s: AppState, day: Day?): Work? = day?.counts?.let { Planner.work(it, day.newTarget, s.settings.speed) }

    fun finishTime(settings: Settings, date: Long, pace: Pace): Long {
        val length = settings.dayEnd - settings.dayStart
        return at(date, settings.dayStart + (length * pace.share / 15).roundToInt() * 15)
    }

    /** The date in Anki's terms: until 4:00 it's still yesterday. */
    fun dateOf(time: Long): Long = Instant.ofEpochMilli(time).atZone(zone()).minusHours(4).toLocalDate().toEpochDay()

    private fun at(date: Long, minute: Int): Long =
        LocalDate.ofEpochDay(date).plusDays((minute / 1440).toLong()).atTime(minute % 1440 / 60, minute % 60).atZone(zone()).toInstant().toEpochMilli()

    private fun planTime(settings: Settings, date: Long) = max(at(date, settings.dayStart) - PLAN_BEFORE, at(date, 4 * 60))

    private fun newId(day: Day) = (day.blocks.maxOfOrNull { it.id } ?: 0) + 1

    private fun Day.with(block: Block) = copy(blocks = blocks.map { if (it.id == block.id) block else it }.sortedBy { it.start })

    private fun Day.counted(fresh: Counts?, time: Long) = if (fresh == null) this else copy(counts = fresh, countsAt = time)

    internal fun nextAlarm(s: AppState, t: Long): Long? {
        if (!s.setupDone) return null
        val times = mutableListOf<Long>()
        val session = s.session
        if (session != null && session.paused) {
            times += session.pausedAt + PAUSE_LIMIT
        } else if (session != null) {
            times += session.end
            if (session.checkAt > 0) times += session.checkAt
            if (session.sampleAt > 0) times += session.sampleAt
        } else {
            s.day?.open?.forEach {
                times += when (it.status) {
                    BlockStatus.Planned -> it.start
                    BlockStatus.Due -> it.start + NUDGE_AFTER
                    else -> it.start + MISS_AFTER
                }
            }
        }
        val today = dateOf(t)
        times += planTime(s.settings, today).takeIf { it > t } ?: planTime(s.settings, today + 1)
        return max(t + 1000, times.min())
    }

    companion object {
        const val NUDGE_AFTER = 10 * MINUTE
        const val MISS_AFTER = 20 * MINUTE
        /** A block paused for this long ends, and its remaining cards are planned again. */
        const val PAUSE_LIMIT = 20 * MINUTE
        const val PLAN_BEFORE = 15 * MINUTE
        private const val SYNC_CHECK = 45_000L
        /** More cards than anyone answers in [SYNC_CHECK]: they came from a sync. */
        private const val SYNC_JUMP = 20
        /** The same for a running block. */
        private const val MOST_PER_MINUTE = 30
        private const val KEEP_DAYS = 60
        private const val KEEP_BLOCKS = 200
    }
}
