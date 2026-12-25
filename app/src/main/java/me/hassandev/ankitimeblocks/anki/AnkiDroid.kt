package me.hassandev.ankitimeblocks.anki

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.json.JSONArray

/**
 * What Anki says about today. [learn], [review] and [new] are the numbers on AnkiDroid's deck list,
 * daily limits included. [doneToday] and [introducedToday] count distinct cards since Anki's day began.
 */
@Serializable
data class Counts(
    val learn: Int,
    val review: Int,
    val new: Int,
    val doneToday: Int = 0,
    val introducedToday: Int = 0,
) {
    val due get() = learn + review
}

enum class AnkiAccess { Ready, NotInstalled, NoPermission }

interface AnkiSource {
    fun access(): AnkiAccess

    /** Null when AnkiDroid can't answer right now, for example while it is syncing. */
    suspend fun counts(): Counts?
}

/** Reads the collection through AnkiDroid's content provider. It never writes to it. */
class AnkiDroid(private val context: Context) : AnkiSource {

    override fun access(): AnkiAccess = when {
        context.packageManager.resolveContentProvider(AUTHORITY, PackageManager.ComponentInfoFlags.of(0)) == null -> AnkiAccess.NotInstalled
        context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED -> AnkiAccess.NoPermission
        else -> AnkiAccess.Ready
    }

    override suspend fun counts(): Counts? = withContext(Dispatchers.IO) {
        if (access() != AnkiAccess.Ready) return@withContext null
        runCatching {
            var learn = 0; var review = 0; var new = 0
            context.contentResolver.query(uri("decks"), arrayOf("deck_name", "deck_count"), null, null, null)!!.use { c ->
                while (c.moveToNext()) {
                    // A parent deck's numbers already include its subdecks.
                    if ("::" in c.getString(0)) continue
                    val n = JSONArray(c.getString(1))
                    learn += n.getInt(0); review += n.getInt(1); new += n.getInt(2)
                }
            }
            Counts(learn, review, new, find("rated:1"), find("introduced:1"))
        }.getOrNull()
    }

    /** How many cards match a search in Anki's browser syntax. */
    private fun find(search: String): Int =
        context.contentResolver.query(uri("cards"), arrayOf("_id"), search, null, null)!!.use { it.count }

    /**
     * Opens AnkiDroid. With [sync] it starts over at the deck list, because that is when it syncs with
     * AnkiWeb: if automatic sync is on in its settings and the last sync was over ten minutes ago.
     * (Its DO_SYNC intent is no use: 2.25.3 cancels the sync at once, then skips the automatic one.)
     */
    fun openIntent(sync: Boolean): Intent? = context.packageManager.getLaunchIntentForPackage(PACKAGE)?.apply {
        if (sync) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    private fun uri(path: String) = Uri.parse("content://$AUTHORITY/$path")

    companion object {
        const val PACKAGE = "com.ichi2.anki"
        const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        private const val AUTHORITY = "com.ichi2.anki.flashcards"
    }
}
