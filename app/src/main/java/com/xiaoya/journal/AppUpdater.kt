package com.xiaoya.journal

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal class AppUpdater {
    val installedVersion get() = BuildConfig.VERSION_NAME

    suspend fun check(): UpdateRelease? = withContext(Dispatchers.IO) {
        val release = fetchLatestRelease { url ->
            ensureActive()
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "xiaoya-journal")
                if (connection.responseCode != 200) throw IOException("Release API returned ${connection.responseCode}")
                val deadline = SystemClock.elapsedRealtime() + 10_000
                connection.inputStream.use { source ->
                    val buffer = ByteArray(4096)
                    val bytes = ByteArrayOutputStream()
                    while (true) {
                        ensureActive()
                        if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Release check timed out")
                        val count = source.read(buffer)
                        if (count == -1) break
                        if (bytes.size() + count > 512 * 1024) throw IOException("Release response too large")
                        bytes.write(buffer, 0, count)
                    }
                    bytes.toString(Charsets.UTF_8.name())
                }
            } finally {
                connection.disconnect()
            }
        }
        ensureActive()
        release.takeIf { it.isNewerThan(installedVersion) }
    }
}

internal fun fetchLatestRelease(fetch: (String) -> String): UpdateRelease {
    try {
        return UpdateRelease.parse(fetch(UpdateLinks.LATEST_API))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: IOException) {
        // GitHub may be unreachable; the proxy receives only the public URL.
    } catch (_: org.json.JSONException) {
        // A gateway may return a non-API response with HTTP 200.
    } catch (_: IllegalArgumentException) {
        // Try the fallback if the primary endpoint did not return a stable release.
    }
    return UpdateRelease.parse(fetch(UpdateLinks.primary(UpdateLinks.LATEST_API)))
}
