package me.hassandev.ankitimeblocks

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import me.hassandev.ankitimeblocks.anki.AnkiDroid
import me.hassandev.ankitimeblocks.anki.AnkiSource
import me.hassandev.ankitimeblocks.plan.Engine
import me.hassandev.ankitimeblocks.system.Alarms
import me.hassandev.ankitimeblocks.system.FileStore
import me.hassandev.ankitimeblocks.system.Notifier
import me.hassandev.ankitimeblocks.update.UpdateWorker
import me.hassandev.ankitimeblocks.update.Updater

open class TimeBlocksApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val ankiDroid by lazy { AnkiDroid(this) }
    open val anki: AnkiSource get() = ankiDroid
    val engine by lazy { Engine(FileStore(this), anki, Notifier(this), Alarms(this)::set) }
    val updater by lazy { Updater(this, scope) }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        UpdateWorker.schedule(this)
    }
}

val Context.app get() = applicationContext as TimeBlocksApp
