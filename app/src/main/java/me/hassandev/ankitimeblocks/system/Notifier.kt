package me.hassandev.ankitimeblocks.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import java.util.Date
import me.hassandev.ankitimeblocks.MainActivity
import me.hassandev.ankitimeblocks.R
import me.hassandev.ankitimeblocks.model.Block
import me.hassandev.ankitimeblocks.model.Day
import me.hassandev.ankitimeblocks.model.MINUTE
import me.hassandev.ankitimeblocks.model.Offer
import me.hassandev.ankitimeblocks.model.OfferKind
import me.hassandev.ankitimeblocks.model.Session
import me.hassandev.ankitimeblocks.plan.Engine
import me.hassandev.ankitimeblocks.plan.Notices
import me.hassandev.ankitimeblocks.plan.Work

fun Context.clock(time: Long): String = DateFormat.getTimeFormat(this).format(Date(time))

/** Seconds as "12:05". */
fun timer(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** "76 reviews and 20 new cards" */
fun Work.cards(): String = listOfNotNull(
    plural(reviews, "review").takeIf { reviews > 0 },
    plural(new, "new card").takeIf { new > 0 },
).joinToString(" and ")

val Offer.text get() = when (kind) {
    OfferKind.Target -> "You've done the cards for this block"
    OfferKind.Everything -> "That's everything for today"
    OfferKind.Slowing -> "You're slowing down. The rest can wait for a later block"
    OfferKind.More -> "A few more minutes would finish this block's cards"
}

val Offer.button get() = if (kind == OfferKind.More) "Add $minutes min" else "Finish now"

class Notifier(private val context: Context) : Notices {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun dayPlanned(day: Day, work: Work) {
        val blocks = day.open
        if (blocks.isEmpty()) return
        post(
            DAY,
            builder(PLAN, "${plural(blocks.size, "Anki block")} today", "${work.cards().replaceFirstChar { it.uppercase() }}, from ${context.clock(blocks.first().start)} to ${context.clock(blocks.last().end)}.")
                .addAction(0, "Change", open())
                .addAction(0, "Take the day off", action(ActionReceiver.OFF)),
        )
    }

    fun clearDay() = manager.cancel(DAY)

    override fun blockDue(block: Block, reminder: Boolean, work: Work?) {
        val left = work?.cards()?.let { "$it left today." } ?: "Open Anki and review until the timer ends."
        post(
            BLOCK,
            builder(BLOCKS, if (reminder) "Your ${block.minutes} minutes of Anki are waiting" else "Time for ${block.minutes} minutes of Anki", left.replaceFirstChar { it.uppercase() })
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(start())
                .addAction(0, "Start", start())
                .addAction(0, "In 15 min", action(ActionReceiver.SNOOZE))
                .addAction(0, "Skip", action(ActionReceiver.SKIP))
                // The block counts as missed by then.
                .setTimeoutAfter(Engine.MISS_AFTER + MINUTE),
        )
        manager.cancel(DONE)
    }

    override fun clearBlock() = manager.cancel(BLOCK)

    /** The countdown, or the time it stopped at. On Android 16 and up it also sits in the status bar while AnkiDroid is open. */
    override fun running(session: Session) {
        manager.cancel(DONE)
        post(
            RUNNING,
            (if (session.paused) paused(session) else counting(session))
                .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setRequestPromotedOngoing(true)
                .addAction(0, if (session.paused) "Resume" else "Pause", action(if (session.paused) ActionReceiver.RESUME else ActionReceiver.PAUSE))
                .addAction(0, "5 min more", action(ActionReceiver.EXTEND))
                .addAction(0, "Finish", action(ActionReceiver.FINISH)),
        )
    }

    private fun counting(session: Session) = builder(TIMER, "Anki block", "Review until the timer ends.")
        .setShowWhen(true)
        .setWhen(session.end)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)

    private fun paused(session: Session) =
        builder(TIMER, "Paused, ${timer(session.secondsLeft(session.pausedAt))} left", "Resume by ${context.clock(session.pausedAt + Engine.PAUSE_LIMIT)} or the block ends.")
            .setShowWhen(false)
            .setShortCriticalText("Paused")

    override fun clearRunning() = manager.cancel(RUNNING)

    /** Shows over AnkiDroid without a sound. The timer's own notification stays as it is. */
    override fun offer(offer: Offer) = post(
        OFFER,
        builder(OFFERS, offer.text, "Ignore this to keep going as planned.")
            .addAction(0, offer.button, action(ActionReceiver.ACCEPT))
            .setTimeoutAfter(3 * MINUTE),
    )

    override fun clearOffer() = manager.cancel(OFFER)

    override fun blockDone(cards: Int?, day: Day, work: Work?) {
        val next = day.next
        val after = when {
            work?.none == true -> "That was everything for today."
            next != null -> "Next block at ${context.clock(next.start)}, ${plural(day.open.size, "block")} left."
            else -> "No more blocks today."
        }
        post(
            DONE,
            builder(FINISHED, "Block finished", if (cards == null) after else "${plural(cards, "card")} done. $after")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .apply { if (work?.none != true) addAction(0, "Keep going", start()) },
        )
    }

    fun update(title: String, text: String, tap: PendingIntent?) =
        post(UPDATE, builder(UPDATES, title, text).setContentIntent(tap ?: open()))

    fun clearUpdate() = manager.cancel(UPDATE)

    private fun builder(channel: String, title: String, text: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .setContentIntent(open())

    private fun post(id: Int, builder: NotificationCompat.Builder) {
        if (manager.areNotificationsEnabled()) manager.notify(id, builder.build() as Notification)
    }

    private fun open() = PendingIntent.getActivity(
        context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun start() = PendingIntent.getActivity(
        context, 2, Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(name: String) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction(name),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val PLAN = "plan"
        private const val BLOCKS = "blocks"
        private const val TIMER = "timer"
        private const val FINISHED = "finished"
        private const val UPDATES = "updates"
        private const val OFFERS = "offers"

        private const val DAY = 1
        private const val BLOCK = 2
        private const val RUNNING = 3
        private const val DONE = 4
        private const val UPDATE = 5
        private const val OFFER = 6

        fun createChannels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(BLOCKS, "Time for a block", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
                NotificationChannel(FINISHED, "Block finished", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
                NotificationChannel(OFFERS, "Suggestions during a block", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
                NotificationChannel(TIMER, "Timer", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(PLAN, "Plan for the day", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }
}
