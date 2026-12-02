package com.xiaoya.journal

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class UpdateReleaseTest {
    private val repo = "https://github.com/p-nickzhang-q/baby-feeding-app"
    private val asset = """{"name":"xiaoya-journal.apk","state":"uploaded","size":12500000,
        "browser_download_url":"https://example.org/wrong.apk"}"""

    private fun response(tag: String = "v0.10.0", assets: String = asset) = """
        {"tag_name":"$tag","draft":false,"prerelease":false,"body":"Release notes",
         "html_url":"https://example.org/wrong-release","assets":[$assets]}
    """.trimIndent()

    @Test fun comparesStableVersionsNumerically() {
        val release = UpdateRelease.parse(response())
        assertTrue(release.isNewerThan("0.9.9"))
        assertFalse(release.isNewerThan("0.10.0"))
        assertFalse(release.isNewerThan("1.0.0"))
    }

    @Test fun buildsLinksFromKnownRepositoryAndExactApkName() {
        val release = UpdateRelease.parse(response(assets = """{"name":"other.apk","size":1},$asset"""))
        val apk = "$repo/releases/download/v0.10.0/xiaoya-journal.apk"
        assertEquals("$repo/releases/tag/v0.10.0", release.pageUrl)
        assertEquals(apk, release.apkUrl)
        assertEquals(12_500_000L, release.apkSize)
        assertEquals("https://gh-proxy.com/$apk", UpdateLinks.primary(requireNotNull(release.apkUrl)))
        assertEquals("https://ghfast.top/$apk", UpdateLinks.backup(requireNotNull(release.apkUrl)))
    }

    @Test fun fallsBackToReleasePageWithoutAnUploadedApk() {
        for (assets in listOf("", asset.replace("uploaded", "new"), "$asset,$asset")) {
            val release = UpdateRelease.parse(response(assets = assets))
            assertNull(release.apkUrl)
            assertEquals("$repo/releases/tag/v0.10.0", release.pageUrl)
        }
    }

    @Test fun rejectsUnstableOrMalformedTags() {
        for (tag in listOf("v0.10.0-beta", "v0.10", "v0.010.0", "v0.10.0/other", "v0.2147483648.0")) {
            assertThrows(IllegalArgumentException::class.java) { UpdateRelease.parse(response(tag)) }
        }
        for (key in listOf("draft", "prerelease")) {
            assertThrows(IllegalArgumentException::class.java) {
                UpdateRelease.parse(response().replace("\"$key\":false", "\"$key\":true"))
            }
        }
    }

    @Test fun checksGithubFirstWithoutUsingProxyOnSuccess() {
        val requests = mutableListOf<String>()
        fetchLatestRelease { requests.add(it); response() }
        assertEquals(listOf(UpdateLinks.LATEST_API), requests)
    }

    @Test fun triesPrimaryProxyForUnreachableOrInvalidGithubResponse() {
        val expected = listOf(UpdateLinks.LATEST_API, "https://gh-proxy.com/${UpdateLinks.LATEST_API}")
        for (invalid in listOf(null, "<html>Bad gateway</html>")) {
            val requests = mutableListOf<String>()
            val release = fetchLatestRelease { url ->
                requests.add(url)
                if (url == expected.first()) invalid ?: throw IOException("unreachable") else response()
            }
            assertEquals(expected, requests)
            assertEquals("0.10.0", release.versionName)
        }
    }

    @Test fun doesNotRetryAfterCancellation() {
        val requests = mutableListOf<String>()
        assertThrows(CancellationException::class.java) {
            fetchLatestRelease { requests.add(it); throw CancellationException() }
        }
        assertEquals(listOf(UpdateLinks.LATEST_API), requests)
    }
}
