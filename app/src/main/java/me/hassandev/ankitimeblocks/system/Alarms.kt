package me.hassandev.ankitimeblocks.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.hassandev.ankitimeblocks.app

/** The engine's single alarm. USE_EXACT_ALARM is granted at install, so there is no permission to ask for. */
class Alarms(private val context: Context) {
    fun set(at: Long?) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val tick = PendingIntent.getBroadcast(
            context, 0, Intent(context, TickReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) manager.cancel(tick) else manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick)
    }
}

/** The alarm, and the moments Android has thrown it away: restart, clock change, app update. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        work(context) {
            if (action == Intent.ACTION_MY_PACKAGE_REPLACED) context.app.updater.onUpdated()
            if (action == Intent.ACTION_MY_PACKAGE_REPLACED || action == Intent.ACTION_BOOT_COMPLETED) context.app.engine.restore()
            else context.app.engine.tick()
        }
    }
}

/** Buttons on notifications that don't open anything. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val engine = context.app.engine
        work(context) {
            when (intent.action) {
                SNOOZE -> engine.snooze(15)
                SKIP -> engine.skip()
                EXTEND -> engine.extend(5)
                PAUSE -> engine.pause()
                RESUME -> engine.resume()
                FINISH -> engine.finishBlock()
                ACCEPT -> engine.acceptOffer()
                OFF -> { Notifier(context).clearDay(); engine.setDayOff(true) }
            }
        }
    }

    companion object {
        const val SNOOZE = "snooze"
        const val SKIP = "skip"
        const val EXTEND = "extend"
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val FINISH = "finish"
        const val ACCEPT = "accept"
        const val OFF = "off"
    }
}

/** Runs [block] past the end of onReceive. Android allows about ten seconds. */
private fun BroadcastReceiver.work(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    context.app.scope.launch {
        try {
            withTimeoutOrNull(9_000) { block() } ?: Log.w("TickReceiver", "Took too long")
        } catch (e: Exception) {
            Log.e("TickReceiver", "Failed", e)
        } finally {
            pending.finish()
        }
    }
}
