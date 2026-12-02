package com.xiaoya.journal

import org.json.JSONObject

internal object UpdateLinks {
    private const val REPO = "p-nickzhang-q/baby-feeding-app"
    const val GITHUB = "https://github.com/$REPO"
    const val LATEST_PAGE = "$GITHUB/releases/latest"
    const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    const val APK_NAME = "xiaoya-journal.apk"

    fun primary(url: String) = "https://gh-proxy.com/$url"
    fun backup(url: String) = "https://ghfast.top/$url"
}

private data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion) = compareValuesBy(this, other,
        ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    companion object {
        private val stable = Regex("(0|[1-9][0-9]{0,9})\\.(0|[1-9][0-9]{0,9})\\.(0|[1-9][0-9]{0,9})")

        fun parse(value: String): ReleaseVersion {
            val parts = requireNotNull(stable.matchEntire(value)) { "Invalid stable version" }.groupValues
            return ReleaseVersion(parts[1].toInt(), parts[2].toInt(), parts[3].toInt())
        }
    }
}

internal class UpdateRelease private constructor(
    val versionName: String, val notes: String, val apkSize: Long?,
) {
    val pageUrl get() = "${UpdateLinks.GITHUB}/releases/tag/v$versionName"
    val apkUrl get() = apkSize?.let { "${UpdateLinks.GITHUB}/releases/download/v$versionName/${UpdateLinks.APK_NAME}" }

    fun isNewerThan(installed: String) = ReleaseVersion.parse(versionName) > ReleaseVersion.parse(installed)

    companion object {
        fun parse(raw: String): UpdateRelease {
            val json = JSONObject(raw)
            require(json.opt("draft") == false && json.opt("prerelease") == false)
            val tag = json.getString("tag_name")
            require(tag.startsWith("v"))
            val versionName = tag.drop(1)
            ReleaseVersion.parse(versionName)
            val assets = json.getJSONArray("assets")
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.opt("name") == UpdateLinks.APK_NAME }
            val size = apks.singleOrNull()?.takeIf { it.opt("state") == "uploaded" }
                ?.optLong("size")?.takeIf { it > 0L }
            // Build links from the fixed repo and validated tag, never from response URLs.
            return UpdateRelease(versionName, (json.opt("body") as? String).orEmpty().take(12_000), size)
        }
    }
}
