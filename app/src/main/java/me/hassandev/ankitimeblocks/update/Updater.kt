package me.hassandev.ankitimeblocks.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import me.hassandev.ankitimeblocks.BuildConfig
import me.hassandev.ankitimeblocks.app
import me.hassandev.ankitimeblocks.system.AppJson
import me.hassandev.ankitimeblocks.system.Notifier

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val version: String, val progress: Float?) : UpdateState
    /** Handed to Android. It asks for a confirmation the first time at most. */
    data class Installing(val version: String) : UpdateState
    /** Android wants the user's OK; [confirm] opens its prompt. */
    data class NeedsConfirm(val version: String, val confirm: Intent) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Keeps the app current from this repo's GitHub releases: finds a newer one, downloads its APK, checks it
 * is really this app signed with the same key, and installs it.
 */
class Updater(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String = BuildConfig.VERSION_NAME
    private val mutex = Mutex()
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val downloadDir get() = File(context.cacheDir, "update")
    private val notifier = Notifier(context)

    val canInstall get() = context.packageManager.canRequestPackageInstalls()

    /** The user pressed "Check for updates". */
    fun checkNow() { scope.launch { run(asked = true) } }

    /** On opening the app: quietly, at most once an hour. */
    fun checkOnOpen() {
        if (System.currentTimeMillis() - prefs.getLong(CHECKED_AT, 0) < 60 * 60_000) return
        scope.launch { runQuietly() }
    }

    /** Installs a newer release on its own, unless that is switched off or a block is running. */
    suspend fun runQuietly() {
        val engine = context.app.engine.state.value
        // Installing restarts the app; the timer would survive it, but there's no hurry.
        if (BuildConfig.DEBUG || !engine.settings.autoUpdate || engine.session != null || !canInstall) return
        run(asked = false)
    }

    private suspend fun run(asked: Boolean) {
        // Whoever holds the lock is already doing this.
        if (!mutex.tryLock()) return
        try {
            if (asked) _state.value = UpdateState.Checking
            val release = newerRelease(fetch(), currentVersion)
            prefs.edit { putLong(CHECKED_AT, System.currentTimeMillis()) }
            if (release == null) {
                if (asked) _state.value = UpdateState.UpToDate
                return
            }
            val version = release.tag.removePrefix("v")
            // Android asked about this one before and got no yes: leave it to the settings button.
            if (!asked && prefs.getString(ASKED, null) == version) return
            val file = download(version, updateApk(release)!!)
            withContext(Dispatchers.IO) { verify(file) }
            _state.value = UpdateState.Installing(version)
            withContext(Dispatchers.IO) { install(file) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Updater", "Update failed", e)
            _state.value = if (!asked) UpdateState.Idle else UpdateState.Failed(
                when (e) {
                    is UpdateException -> e.message!!
                    is IOException -> "Couldn't reach GitHub. Check your connection and try again."
                    else -> e.message ?: "Something went wrong."
                },
            )
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun fetch(): List<GitHubRelease> = withContext(Dispatchers.IO) {
        val conn = open(ReleaseSource.API_URL)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = conn.responseCode) {
                in 200..299 -> AppJson.decodeFromString(conn.inputStream.bufferedReader().use { it.readText() })
                403, 429 -> throw UpdateException("GitHub is limiting requests right now. Try again in a while.")
                else -> throw UpdateException("GitHub answered $code.")
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun download(version: String, asset: GitHubAsset): File = withContext(Dispatchers.IO) {
        downloadDir.deleteRecursively()
        downloadDir.mkdirs()
        val file = File(downloadDir, "update.apk")
        _state.value = UpdateState.Downloading(version, null)
        val conn = open(asset.url)
        try {
            if (conn.responseCode !in 200..299) throw UpdateException("GitHub answered ${conn.responseCode} for the download.")
            // GitHub redirects release files to its own file host; it must still be https.
            if (conn.url.protocol != "https") throw UpdateException("The download wasn't served over https.")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: asset.size.takeIf { it > 0 }
            var done = 0L
            var shown = -1
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (done > MAX_APK_BYTES) throw UpdateException("The download is unexpectedly large.")
                        val percent = total?.let { (done * 100 / it).toInt().coerceIn(0, 100) } ?: continue
                        if (percent != shown) {
                            shown = percent
                            _state.value = UpdateState.Downloading(version, percent / 100f)
                        }
                    }
                }
            }
            if (total != null && done != total) throw UpdateException("The download stopped early. Try again.")
            file
        } finally {
            conn.disconnect()
        }
    }

    /** Android would refuse a wrong APK too, but with a worse explanation. */
    private fun verify(file: File) {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val apk = context.packageManager.getPackageArchiveInfo(file.path, flags) ?: throw UpdateException("The downloaded file isn't a valid app.")
        val mine = context.packageManager.getPackageInfo(context.packageName, flags)
        if (apk.packageName != context.packageName) throw UpdateException("The download is a different app.")
        if (apk.longVersionCode <= mine.longVersionCode) throw UpdateException("The download isn't newer than this copy.")
        if (signers(mine).isEmpty() || signers(mine) != signers(apk)) {
            throw UpdateException("The update is signed with a different key than this copy, so Android can't install it.")
        }
    }

    private fun signers(info: PackageInfo) = info.signingInfo?.apkContentsSigners?.toSet().orEmpty()

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        // Leftovers of an install that was never confirmed.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutable: the installer adds the status extras.
            val result = PendingIntent.getBroadcast(
                context, id, Intent(context, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(result.intentSender)
        }
    }

    internal fun onInstallStatus(status: Int, message: String?, confirm: Intent?) {
        val version = (_state.value as? UpdateState.Installing)?.version ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                prefs.edit { putString(ASKED, version) }
                _state.value = UpdateState.NeedsConfirm(version, confirm)
                // Works only while the app is on screen; the notification covers the rest.
                runCatching { context.startActivity(confirm) }
                notifier.update(
                    "Version $version is ready", "Tap to install it.",
                    PendingIntent.getActivity(context, 0, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                )
            }
            // Android stops this process to replace the app; see onUpdated.
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> { notifier.clearUpdate(); _state.value = UpdateState.Idle }
            else -> { notifier.clearUpdate(); _state.value = UpdateState.Failed("Android couldn't install the update${message?.let { ": $it" } ?: "."}") }
        }
    }

    /** The first moment of the new version. */
    fun onUpdated() {
        downloadDir.deleteRecursively()
        prefs.edit { remove(ASKED) }
        notifier.update("Updated to version $currentVersion", "Anki Time Blocks is up to date.", null)
    }

    private fun open(url: String): HttpURLConnection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 60_000
        setRequestProperty("User-Agent", "AnkiTimeBlocks/$currentVersion (Android)")
    }

    private companion object {
        const val CHECKED_AT = "checked_at"
        /** The version Android last asked the user to confirm. */
        const val ASKED = "asked"
        const val MAX_APK_BYTES = 100L * 1024 * 1024
    }
}

private class UpdateException(message: String) : Exception(message)

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.app.updater.onInstallStatus(
        intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
        intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java),
    )
}

/** Looks for a new release every few hours, whether or not the app is opened. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.app.updater.runQuietly()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val work = PeriodicWorkRequestBuilder<UpdateWorker>(4, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("update-check", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
