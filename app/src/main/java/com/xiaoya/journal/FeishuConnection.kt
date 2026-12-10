package com.xiaoya.journal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

internal data class FeishuTable(val baseId: String, val tableId: String) {
    companion object {
        fun fromLink(link: String): FeishuTable? {
            val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (uri.scheme != "https" || uri.userInfo != null || uri.port != -1 ||
                !host.endsWith(".feishu.cn")) return null
            val base = Regex("/base/([A-Za-z0-9]{1,128})/?").matchEntire(uri.rawPath)?.groupValues?.get(1)
                ?: return null
            val tables = uri.rawQuery.orEmpty().split('&').filter { it.startsWith("table=") }
            val table = tables.singleOrNull()?.substringAfter('=') ?: return null
            if (!Regex("tbl[A-Za-z0-9]{1,125}").matches(table)) return null
            return FeishuTable(base, table)
        }
    }
}

// Not a data class: avoid including the credential in a generated toString().
internal class FeishuConfig(val appId: String, val secret: String, val link: String)

internal enum class FeishuOperation { AUTH, READ, LIST_TABLES, CREATE_TABLE, CREATE_RECORD }

internal class FeishuTrialTableMissing : IOException()

internal data class FeishuProbe(val year: Int, val id: UUID) {
    val code: String get() = "$year-$id"
    val rowText: String get() = "$code | 虚构喂奶记录 · 奶粉 42 mL"

    companion object {
        private val format = Regex("([1-9][0-9]{3})-([0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})")

        fun parse(text: String): FeishuProbe? {
            val match = format.matchEntire(text.trim()) ?: return null
            return FeishuProbe(match.groupValues[1].toInt(), UUID.fromString(match.groupValues[2]))
        }
    }
}

internal class FeishuApiError(val operation: FeishuOperation, val status: Int, val code: Int?) : IOException()

internal class FeishuMissingScope(val scope: String) : IOException()

internal data class FeishuYearTable(val name: String, val created: Boolean)

internal fun feishuTrialTableName(year: Int): String {
    require(year in 1..9999)
    return "小芽手记试用 $year 记录"
}

internal class FeishuConnection(
    private val request: (URI, JSONObject?, String?, FeishuOperation) -> JSONObject = ::feishuRequest,
) {
    // The pasted link supplies identifiers, never a network destination.
    suspend fun check(config: FeishuConfig): Int = withContext(Dispatchers.IO) {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        val token = authorize(config, "base:record:retrieve")
        ensureActive()
        request(URI("${tableUrl(table)}/${table.tableId}/records/search?page_size=1"),
            JSONObject(), token, FeishuOperation.READ).getJSONObject("data").getInt("total").also {
            if (it < 0) throw IOException()
        }
    }

    suspend fun checkSwitchDestination(config: FeishuConfig) = withContext(Dispatchers.IO) {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        check(config)
        val listed = listTables(table, authorize(config, "base:table:read"))
        if (listed.none { it.second == table.tableId }) throw SharingFormatError()
        ensureActive()
        authorize(config, "base:record:create")
        ensureActive()
        authorize(config, "base:table:create")
        Unit
    }

    suspend fun prepareTrialYear(config: FeishuConfig, year: Int): FeishuYearTable = withContext(Dispatchers.IO) {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        val name = feishuTrialTableName(year)
        val fields = JSONArray().put(JSONObject().put("field_name", FeishuTrialRecords.ID).put("type", 1))
        val (_, created) = prepareTable(config, table, name, fields)
        FeishuYearTable(name, created)
    }

    suspend fun verifyStructuredTrial(config: FeishuConfig, year: Int): Int = withContext(Dispatchers.IO) {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        val fixtures = FeishuTrialRecords.examples(table.baseId, year)
        val name = FeishuTrialRecords.tableName(year)
        val (id, _) = prepareTable(config, table, name, FeishuTrialRecords.schema())
        val records = "${tableUrl(table)}/$id/records"
        val readToken = authorize(config, "base:record:retrieve")
        fun query() = FeishuTrialRecords.verifyRows(request(URI("$records/search?page_size=10"),
            FeishuTrialRecords.query(fixtures), readToken, FeishuOperation.READ).getJSONObject("data"), fixtures)
        ensureActive()
        val existing = query()
        val missing = fixtures.filterNot { it.id in existing }
        if (missing.isEmpty()) return@withContext fixtures.size
        ensureActive()
        val writeToken = authorize(config, "base:record:create")
        for (entry in missing) {
            ensureActive()
            request(URI("$records?client_token=${entry.id}"), JSONObject().put("fields", FeishuTrialRecords.encode(entry)),
                writeToken, FeishuOperation.CREATE_RECORD)
        }
        ensureActive()
        if (query().size != fixtures.size) throw FeishuTrialMismatch()
        fixtures.size
    }

    // Validate the entire incoming history before uploading any local changes. No remote update/delete calls.
    suspend fun syncJournal(config: FeishuConfig, local: JournalSharing, trial: Boolean = false): List<JournalRevision> = withContext(Dispatchers.IO) {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        if (local.target != SharingTarget(table.baseId, config.appId)) throw SharingFormatError()
        val readToken = authorize(config, "base:record:retrieve")
        val tables = listTables(table, authorize(config, "base:table:read"))
        val partitions = mutableMapOf<Pair<Int, Int>, String>()
        val growthPartitions = mutableMapOf<Pair<Int, Int>, String>()
        val partition = SharingFields.partition(trial)
        val growthPartition = SharingFields.growthPartition(trial)
        for ((name, id) in tables) {
            val growthMatch = growthPartition.matchEntire(name)
            val match = growthMatch ?: partition.matchEntire(name) ?: continue
            val key = match.groupValues[1].toInt() to (match.groupValues[2].toIntOrNull() ?: 1)
            val bucket = if (growthMatch != null) growthPartitions else partitions
            if (bucket.put(key, id) != null) throw SharingFormatError()
        }
        // Fail closed on renamed/deleted partitions, incomplete pages, and duplicate revisions.
        val remote = mutableListOf<JournalRevision>()
        for ((key, id) in partitions) {
            readPartition("${tableUrl(table)}/$id/records", key.first, readToken) { row ->
                if (remote.size >= MAX_REMOTE_REVISIONS) throw SharingLimit()
                remote += row
            }
        }
        for ((key, id) in growthPartitions) {
            readPartition("${tableUrl(table)}/$id/records", key.first, readToken, growth = true) { row ->
                if (remote.size >= MAX_REMOTE_REVISIONS) throw SharingLimit()
                remote += row
            }
        }
        val merged = local.merge(remote)
        if (merged.pending.isEmpty()) return@withContext remote
        val remainingCapacity = MAX_REMOTE_REVISIONS - remote.size
        if (remainingCapacity == 0) throw SharingLimit()
        val writeToken = authorize(config, "base:record:create")
        for (revisionId in merged.pending.take(minOf(16, remainingCapacity))) {
            ensureActive()
            val row = merged.revisions.getValue(revisionId)
            val measured = row.growth != null
            val bucket = if (measured) growthPartitions else partitions
            var part = bucket.keys.filter { it.first == row.year }.maxOfOrNull { it.second } ?: 1
            val body = JSONObject().put("fields", if (measured) SharingFields.encodeGrowth(row) else SharingFields.encode(row))
            while (true) {
                ensureActive()
                if (part > 99) throw SharingLimit()
                val key = row.year to part
                val (id, created) = bucket[key]?.let { it to false }
                    ?: prepareTable(config, table, if (measured) SharingFields.growthTableName(row.year, part, trial)
                        else SharingFields.tableName(row.year, part, trial),
                        if (measured) SharingFields.growthSchema() else SharingFields.schema())
                bucket[key] = id
                val url = "${tableUrl(table)}/$id/records"
                val full = try {
                    request(URI("$url?client_token=${row.id}"), body, writeToken, FeishuOperation.CREATE_RECORD)
                    false
                } catch (e: FeishuApiError) {
                    if (e.code != RECORD_LIMIT) throw e
                    true
                }
                var foundCount = 0
                readPartition(url, row.year, readToken, SharingFields.search(row.id), growth = measured) { found ->
                    if (found != row || ++foundCount != 1) throw SharingFormatError()
                }
                if (foundCount == 1) break
                if (!full) throw SharingFormatError()
                if (created) throw SharingLimit()
                // A full response can follow an earlier successful write whose response was lost.
                // Only advance if the exact revision is absent in the original table.
                part++
            }
            remote += row
        }
        remote
    }

    private suspend fun readPartition(url: String, year: Int, token: String, filter: JSONObject = JSONObject(),
        growth: Boolean = false, onRow: (JournalRevision) -> Unit) {
        var cursor: String? = null
        val seen = mutableSetOf<String>()
        repeat(2_001) {
            coroutineContext.ensureActive()
            val query = cursor?.let { "&page_token=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val data = request(URI("$url/search?page_size=50$query"), filter, token, FeishuOperation.READ).getJSONObject("data")
            val size = readItems(data) { item ->
                (if (growth) SharingFields.readGrowth(item, year) else SharingFields.read(item, year))?.let(onRow)
            }
            if (!data.getBoolean("has_more")) return
            if (size == 0) throw SharingFormatError()
            cursor = pageToken(data, seen)
        }
        throw SharingLimit()
    }

    private suspend fun prepareTable(config: FeishuConfig, table: FeishuTable, name: String, fields: JSONArray): Pair<String, Boolean> {
        val token = authorize(config, "base:table:read")
        findTable(table, name, token)?.let { return it to false }
        coroutineContext.ensureActive()
        val writeToken = authorize(config, "base:table:create")
        coroutineContext.ensureActive()
        val body = JSONObject().put("table", JSONObject().put("name", name).put("fields", fields))
        return try {
            val created = request(URI(tableUrl(table)), body, writeToken, FeishuOperation.CREATE_TABLE)
            val id = created.getJSONObject("data").getString("table_id")
            if (!Regex("tbl[A-Za-z0-9]{1,125}").matches(id)) throw IOException()
            id to true
        } catch (e: FeishuApiError) {
            if (e.code != 1254013) throw e
            (findTable(table, name, token) ?: throw e) to false
        }
    }

    suspend fun writeProbe(config: FeishuConfig, probe: FeishuProbe): Unit = withContext(Dispatchers.IO) {
        val url = probeTableUrl(config, probe)
        val readToken = authorize(config, "base:record:retrieve")
        ensureActive()
        if (readProbeAt(url, probe, readToken) != null) return@withContext
        val token = authorize(config, "base:record:create")
        ensureActive()
        // Reuse the same client token if a write succeeds but its response never arrives.
        val body = JSONObject().put("fields", JSONObject().put("记录编号", probe.rowText))
        request(URI("$url?client_token=${probe.id}"), body, token, FeishuOperation.CREATE_RECORD)
        ensureActive()
        if (readProbeAt(url, probe, readToken) == null) throw IOException()
    }

    suspend fun readProbe(config: FeishuConfig, probe: FeishuProbe): String? = withContext(Dispatchers.IO) {
        val url = probeTableUrl(config, probe)
        val token = authorize(config, "base:record:retrieve")
        ensureActive()
        readProbeAt(url, probe, token)
    }

    private suspend fun probeTableUrl(config: FeishuConfig, probe: FeishuProbe): String {
        val table = requireNotNull(FeishuTable.fromLink(config.link))
        val tableToken = authorize(config, "base:table:read")
        val id = findTable(table, feishuTrialTableName(probe.year), tableToken) ?: throw FeishuTrialTableMissing()
        return "${tableUrl(table)}/$id/records"
    }

    private fun readProbeAt(url: String, probe: FeishuProbe, token: String): String? {
        val condition = JSONObject().put("field_name", "记录编号").put("operator", "is")
            .put("value", JSONArray().put(probe.rowText))
        val filter = JSONObject().put("conjunction", "and").put("conditions", JSONArray().put(condition))
        val body = JSONObject().put("field_names", JSONArray().put("记录编号")).put("filter", filter)
        val data = request(URI("$url/search?page_size=2"), body, token, FeishuOperation.READ).getJSONObject("data")
        val items = data.optJSONArray("items")
        val size = items?.length() ?: 0
        if (size > 1 || data.optBoolean("has_more")) throw IOException()
        if (size == 0) return null
        val field = items!!.getJSONObject(0).getJSONObject("fields").get("记录编号")
        val text = when (field) {
            is String -> field
            is JSONArray -> (0 until field.length()).joinToString("") { field.getJSONObject(it).getString("text") }
            else -> throw IOException()
        }
        if (text != probe.rowText) throw IOException()
        return text
    }

    private fun authorize(config: FeishuConfig, scope: String): String {
        val auth = try {
            request(URI("https://accounts.feishu.cn/oauth/v3/token"), JSONObject()
                .put("grant_type", "client_credentials").put("client_id", config.appId)
                .put("client_secret", config.secret).put("scope", scope), null, FeishuOperation.AUTH)
        } catch (e: FeishuApiError) {
            if (e.code == 20068) throw FeishuMissingScope(scope)
            throw e
        }
        return auth.getString("access_token").also {
            if (!Regex("[A-Za-z0-9._~+/=-]{1,8192}").matches(it)) throw IOException()
        }
    }

    private suspend fun findTable(table: FeishuTable, name: String, token: String): String? =
        listTables(table, token).singleOrNull { it.first == name }?.second

    private suspend fun listTables(table: FeishuTable, token: String): List<Pair<String, String>> {
        var page: String? = null
        val visited = mutableSetOf<String>()
        val result = mutableListOf<Pair<String, String>>()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        repeat(5) {
            coroutineContext.ensureActive()
            val query = page?.let { "&page_token=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val data = request(URI("${tableUrl(table)}?page_size=100$query"), null, token, FeishuOperation.LIST_TABLES)
                .getJSONObject("data")
            readItems(data) { item ->
                val id = item.getString("table_id")
                val name = item.getString("name")
                if (!Regex("tbl[A-Za-z0-9]{1,125}").matches(id) || !ids.add(id) || !names.add(name)) throw SharingFormatError()
                result.add(name to id)
            }
            if (!data.getBoolean("has_more")) return result
            page = pageToken(data, visited)
        }
        throw SharingLimit()
    }

    private fun pageToken(data: JSONObject, visited: MutableSet<String>): String = data.getString("page_token")
        .takeIf { it.isNotBlank() && it.length <= 512 && visited.add(it) } ?: throw SharingFormatError()

    private fun readItems(data: JSONObject, visit: (JSONObject) -> Unit): Int {
        val items = data.optJSONArray("items")
        if (items == null && !data.isNull("items")) throw SharingFormatError()
        repeat(items?.length() ?: 0) { visit(items!!.getJSONObject(it)) }
        return items?.length() ?: 0
    }

    private fun tableUrl(table: FeishuTable) = "https://open.feishu.cn/open-apis/bitable/v1/apps/${table.baseId}/tables"

    private companion object {
        const val RECORD_LIMIT = 1254103
        // Bound the full-history pull independently of Feishu's per-table limit.
        const val MAX_REMOTE_REVISIONS = 100_000
    }
}

private fun feishuRequest(url: URI, body: JSONObject?, token: String?, operation: FeishuOperation): JSONObject {
    val connection = url.toURL().openConnection(Proxy.NO_PROXY) as HttpsURLConnection
    try {
        connection.requestMethod = if (body == null) "GET" else "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.useCaches = false
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val ok = status in 200..299
        val stream = if (ok) connection.inputStream else connection.errorStream
        val deadline = System.nanoTime() + 8_000_000_000L
        val response = stream?.use { source ->
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                if (System.nanoTime() >= deadline || result.size() + count > 128 * 1024) throw IOException()
                result.write(buffer, 0, count)
            }
            val text = result.toString(Charsets.UTF_8.name())
            if (ok) JSONObject(text) else runCatching { JSONObject(text) }.getOrNull()
        }
        val code = response?.optInt("code", -1)?.takeUnless { it == -1 }
        if (!ok || code != 0) throw FeishuApiError(operation, status, code)
        return response
    } finally {
        connection.disconnect()
    }
}
