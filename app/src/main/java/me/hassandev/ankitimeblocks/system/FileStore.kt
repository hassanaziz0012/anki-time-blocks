package me.hassandev.ankitimeblocks.system

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import kotlinx.serialization.json.Json
import me.hassandev.ankitimeblocks.model.AppState
import me.hassandev.ankitimeblocks.plan.Store

val AppJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }

/** The whole state in one small JSON file, replaced in one go on every change. */
class FileStore(context: Context) : Store {
    private val file = AtomicFile(File(context.filesDir, "state.json"))

    override fun load(): AppState = when {
        !file.baseFile.exists() -> AppState()
        else -> runCatching { AppJson.decodeFromString<AppState>(file.readFully().decodeToString()) }
            .onFailure { Log.e("FileStore", "Unreadable state, starting over", it) }
            .getOrDefault(AppState())
    }

    override fun save(state: AppState) {
        val out = file.startWrite()
        try {
            out.write(AppJson.encodeToString(state).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
