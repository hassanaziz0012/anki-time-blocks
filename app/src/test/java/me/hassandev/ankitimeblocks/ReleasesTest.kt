package me.hassandev.ankitimeblocks

import me.hassandev.ankitimeblocks.update.AppVersion
import me.hassandev.ankitimeblocks.update.GitHubAsset
import me.hassandev.ankitimeblocks.update.GitHubRelease
import me.hassandev.ankitimeblocks.update.ReleaseSource
import me.hassandev.ankitimeblocks.update.newerRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private fun release(version: String, draft: Boolean = false, pre: Boolean = false, url: String = "${ReleaseSource.DOWNLOAD_PREFIX}v$version/anki-time-blocks-$version.apk") =
        GitHubRelease("v$version", draft, pre, listOf(GitHubAsset("anki-time-blocks-$version.apk", url)))

    @Test fun comparesNumbersNotText() {
        assertTrue(AppVersion.parse("v0.10.0")!! > AppVersion.parse("0.9.3")!!)
        assertEquals(0, AppVersion.parse("1.0")!!.compareTo(AppVersion.parse("1.0.0")!!))
    }

    @Test fun picksTheNewestPublishedRelease() {
        val all = listOf(release("0.2.0"), release("0.10.0"), release("0.11.0", draft = true), release("0.12.0", pre = true))
        assertEquals("v0.10.0", newerRelease(all, "0.1.0")?.tag)
        assertNull(newerRelease(all, "0.10.0"))
    }

    @Test fun ignoresApksFromAnywhereElse() {
        for (url in listOf("https://example.com/v2.0.0/a.apk", "${ReleaseSource.DOWNLOAD_PREFIX}../../../x/y/releases/download/v2.0.0/a.apk", "http://github.com/hassanaziz0012/anki-time-blocks/releases/download/v2.0.0/a.apk")) {
            assertNull(newerRelease(listOf(release("2.0.0", url = url)), "0.1.0"))
        }
        assertNull(newerRelease(listOf(GitHubRelease("v2.0.0")), "0.1.0"))
    }
}
