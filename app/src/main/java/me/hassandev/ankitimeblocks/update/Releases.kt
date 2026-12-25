package me.hassandev.ankitimeblocks.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Where updates come from: this repo's GitHub releases, and nothing else.
 * Kept here (not in the updater) so the rules below can be unit tested.
 */
object ReleaseSource {
    const val OWNER = "hassanaziz0012"
    const val REPO = "anki-time-blocks"
    const val API_URL = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=50"

    /** Every update APK must be downloaded from under this prefix (GitHub then redirects to its own file host). */
    const val DOWNLOAD_PREFIX = "https://github.com/$OWNER/$REPO/releases/download/"
}

/** A GitHub release as the REST API returns it (only the fields used here). */
@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

/** A plain major.minor.patch version; anything after the numbers ("-beta") is ignored. */
data class AppVersion(val parts: List<Int>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val d = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    override fun toString() = parts.joinToString(".")

    companion object {
        /** "v1.2.3", "1.2.3" or "Time Blocks 1.2.3" → 1.2.3; null when there's no number at the start. */
        fun parse(text: String?): AppVersion? {
            val m = Regex("""(\d+(?:\.\d+)*)""").find(text?.trim()?.removePrefix("v")?.removePrefix("V") ?: return null) ?: return null
            return AppVersion(m.value.split('.').map { it.toIntOrNull() ?: return null })
        }
    }
}

/** The newest published release with an APK we'd install, if it's newer than [current]. */
fun newerRelease(releases: List<GitHubRelease>, current: String): GitHubRelease? {
    val now = AppVersion.parse(current) ?: return null
    return releases
        .filter { !it.draft && !it.prerelease && updateApk(it) != null }
        .mapNotNull { r -> AppVersion.parse(r.tag)?.let { it to r } }
        .filter { it.first > now }
        .maxByOrNull { it.first }
        ?.second
}

/** The release's APK, only when it's served from this repo's releases over https. */
fun updateApk(release: GitHubRelease): GitHubAsset? = release.assets.firstOrNull { a ->
    a.name.endsWith(".apk", ignoreCase = true) &&
        a.url.startsWith(ReleaseSource.DOWNLOAD_PREFIX) &&
        // Exactly "<tag>/<file>.apk" after the prefix: no "..", extra slashes or a second host.
        releaseFilePath.matches(a.url.substring(ReleaseSource.DOWNLOAD_PREFIX.length))
}

private val releaseFilePath = Regex("""v?\d[\w.-]*/[\w-]+(\.[\w-]+)*\.apk""")
