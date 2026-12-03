package com.xiaoya.journal

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class FeishuConnectionTest {
    private val config = FeishuConfig("cli_fixture", "dummy-secret", "https://demo.feishu.cn/base/DemoBase?table=tblOld")
    private val tableName = "\u5c0f\u82bd\u624b\u8bb0\u8bd5\u7528 2027 \u8bb0\u5f55"
    private val tablePath = "/open-apis/bitable/v1/apps/DemoBase/tables"

    @Test fun validatesDestinationPermissionsWithoutWritingRowsOrTables() = runBlocking {
        val scopes = mutableListOf<String>()
        val client = FeishuConnection { url, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> {
                    scopes += body!!.getString("scope")
                    auth()
                }
                FeishuOperation.READ -> {
                    assertEquals("$tablePath/tblOld/records/search", url.path)
                    JSONObject().put("data", JSONObject().put("total", 0))
                }
                FeishuOperation.LIST_TABLES -> tablePage("user named table", id = "tblOld")
                else -> error("Switch validation must not write: $operation")
            }
        }
        client.checkSwitchDestination(config)
        assertEquals(listOf("base:record:retrieve", "base:table:read", "base:record:create", "base:table:create"), scopes)
    }

    @Test fun destinationWithoutRequiredScopeIsRejectedWithoutWriting() = runBlocking {
        val client = FeishuConnection { _, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> if (body!!.getString("scope") == "base:record:create") {
                    throw FeishuApiError(operation, 400, 20068)
                } else auth()
                FeishuOperation.READ -> JSONObject().put("data", JSONObject().put("total", 0))
                FeishuOperation.LIST_TABLES -> tablePage("arbitrary", id = "tblOld")
                else -> error("Unexpected write")
            }
        }
        val failure = runCatching { client.checkSwitchDestination(config) }.exceptionOrNull() as FeishuMissingScope
        assertEquals("base:record:create", failure.scope)
    }

    @Test fun reusesYearTableOnSecondPageWithoutWritePermission() = runBlocking {
        val calls = mutableListOf<FeishuOperation>()
        val client = FeishuConnection { url, body, token, operation ->
            calls += operation
            when (operation) {
                FeishuOperation.AUTH -> {
                    assertEquals("accounts.feishu.cn", url.host)
                    assertEquals("base:table:read", body!!.getString("scope"))
                    auth()
                }
                FeishuOperation.LIST_TABLES -> {
                    assertEquals("open.feishu.cn", url.host)
                    assertEquals(tablePath, url.path)
                    assertEquals("test-token", token)
                    assertEquals(null, body)
                    if (url.rawQuery == "page_size=100") tablePage("old", "a&b", "tblOld")
                    else {
                        assertEquals("page_size=100&page_token=a%26b", url.rawQuery)
                        tablePage(tableName)
                    }
                }
                else -> error("Unexpected operation: $operation")
            }
        }
        assertEquals(FeishuYearTable(tableName, false), client.prepareTrialYear(config, 2027))
        assertEquals(listOf(FeishuOperation.AUTH, FeishuOperation.LIST_TABLES, FeishuOperation.LIST_TABLES), calls)
    }

    @Test fun createsYearTableInTheSameBaseOnceAndReusesItOnRetry() = runBlocking {
        var created = false
        val scopes = mutableListOf<String>()
        val client = FeishuConnection { url, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> {
                    scopes += body!!.getString("scope")
                    auth()
                }
                FeishuOperation.LIST_TABLES -> tablePage(if (created) tableName else "old")
                FeishuOperation.CREATE_TABLE -> {
                    assertFalse(created)
                    assertEquals(URI("https://open.feishu.cn$tablePath"), url)
                    val table = body!!.getJSONObject("table")
                    assertEquals(tableName, table.getString("name"))
                    assertEquals(1, table.getJSONArray("fields").getJSONObject(0).getInt("type"))
                    created = true
                    JSONObject("""{"data":{"table_id":"tblYear"}}""")
                }
                else -> error("Unexpected operation: $operation")
            }
        }
        assertTrue(client.prepareTrialYear(config, 2027).created)
        assertFalse(client.prepareTrialYear(config, 2027).created)
        assertEquals(listOf("base:table:read", "base:table:create", "base:table:read"), scopes)
    }

    @Test fun rechecksAfterAnotherDeviceCreatesYearTable() = runBlocking {
        var lookups = 0
        val client = FeishuConnection { _, _, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> auth()
                FeishuOperation.LIST_TABLES -> tablePage(if (++lookups == 1) "old" else tableName)
                FeishuOperation.CREATE_TABLE -> throw FeishuApiError(operation, 200, 1254013)
                else -> error("Unexpected operation: $operation")
            }
        }
        assertFalse(client.prepareTrialYear(config, 2027).created)
        assertEquals(2, lookups)
    }

    @Test fun reportsMissingCreateScopeWithoutAttemptingToWrite() = runBlocking {
        val client = FeishuConnection { _, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> if (body!!.getString("scope") == "base:table:create") {
                    throw FeishuApiError(operation, 400, 20068)
                } else auth()
                FeishuOperation.LIST_TABLES -> tablePage("old")
                else -> error("Unexpected operation: $operation")
            }
        }
        val failure = runCatching { client.prepareTrialYear(config, 2027) }.exceptionOrNull() as FeishuMissingScope
        assertEquals("base:table:create", failure.scope)
    }

    @Test fun anotherClientReadsTheProbeFromItsEncodedYearWithoutDuplicateWrites() = runBlocking {
        val probe = requireNotNull(FeishuProbe.parse("2027-64e7b621-64e7-4ca1-809a-3dfc134e5646"))
        var stored: String? = null
        fun client(allowWrite: Boolean) = FeishuConnection { url, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> {
                    if (!allowWrite) assertFalse(body!!.getString("scope").endsWith(":create"))
                    auth()
                }
                FeishuOperation.LIST_TABLES -> tablePage(tableName)
                FeishuOperation.CREATE_RECORD -> {
                    assertTrue(allowWrite)
                    assertNull(stored)
                    assertEquals("$tablePath/tblYear/records", url.path)
                    assertEquals("client_token=64e7b621-64e7-4ca1-809a-3dfc134e5646", url.query)
                    stored = body!!.getJSONObject("fields").getString("记录编号")
                    JSONObject()
                }
                FeishuOperation.READ -> {
                    assertEquals("$tablePath/tblYear/records/search", url.path)
                    val condition = body!!.getJSONObject("filter").getJSONArray("conditions").getJSONObject(0)
                    assertEquals("is", condition.getString("operator"))
                    val items = JSONArray()
                    if (stored == condition.getJSONArray("value").getString(0)) {
                        items.put(JSONObject().put("fields", JSONObject().put("记录编号",
                            JSONArray().put(JSONObject().put("text", stored)))))
                    }
                    JSONObject().put("data", JSONObject().put("items", items).put("has_more", false))
                }
                else -> error("Unexpected operation: $operation")
            }
        }
        assertNull(client(false).readProbe(config, probe))
        client(true).writeProbe(config, probe)
        client(false).writeProbe(config, probe) // Already present: no create scope or write needed.
        assertEquals("2027-64e7b621-64e7-4ca1-809a-3dfc134e5646 | 虚构喂奶记录 · 奶粉 42 mL",
            client(false).readProbe(config, probe))
    }

    @Test fun refusesToWriteToTheOriginalLinkWhenTheTrialYearTableIsMissing() = runBlocking {
        val probe = requireNotNull(FeishuProbe.parse("2027-64e7b621-64e7-4ca1-809a-3dfc134e5646"))
        val client = FeishuConnection { _, _, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> auth()
                FeishuOperation.LIST_TABLES -> tablePage("old")
                else -> error("Unexpected operation: $operation")
            }
        }
        assertTrue(runCatching { client.writeProbe(config, probe) }.exceptionOrNull() is FeishuTrialTableMissing)
    }

    @Test fun structuredTrialFillsMissingFixturesWithoutDuplicatingAnInterruptedRun() = runBlocking {
        val rows = linkedMapOf<String, JSONObject>()
        var createdTable = false
        var interrupt = true
        var writeCalls = 0
        val client = FeishuConnection { url, body, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> auth()
                FeishuOperation.LIST_TABLES -> tablePage(if (createdTable) "小芽手记试用 2027 四类记录" else tableName)
                FeishuOperation.CREATE_TABLE -> {
                    assertFalse(createdTable)
                    val table = body!!.getJSONObject("table")
                    assertEquals("小芽手记试用 2027 四类记录", table.getString("name"))
                    assertEquals(12, table.getJSONArray("fields").length())
                    createdTable = true
                    JSONObject("""{"data":{"table_id":"tblYear"}}""")
                }
                FeishuOperation.READ -> {
                    assertEquals("$tablePath/tblYear/records/search", url.path)
                    assertEquals(4, body!!.getJSONObject("filter").getJSONArray("conditions").length())
                    JSONObject().put("data", JSONObject().put("has_more", false)
                        .put("items", JSONArray(rows.values.map { JSONObject().put("fields", it) })))
                }
                FeishuOperation.CREATE_RECORD -> {
                    assertEquals("$tablePath/tblYear/records", url.path)
                    val fields = body!!.getJSONObject("fields")
                    val id = fields.getString("记录编号")
                    assertEquals("client_token=$id", url.query)
                    assertNull(rows.put(id, fields))
                    writeCalls++
                    if (interrupt) {
                        interrupt = false
                        throw java.io.IOException("Lost write response")
                    }
                    JSONObject()
                }
            }
        }
        assertTrue(runCatching { client.verifyStructuredTrial(config, 2027) }.exceptionOrNull() is java.io.IOException)
        assertEquals(1, rows.size)
        assertEquals(4, client.verifyStructuredTrial(config, 2027))
        assertEquals(4, client.verifyStructuredTrial(config, 2027))
        assertEquals(4, writeCalls)
        assertEquals(481, rows.values.single { it.getString("类型") == "喂奶" }.getInt("亲喂秒数"))
        val sleep = rows.values.single { it.getString("类型") == "睡眠" }
        assertEquals(java.time.Instant.parse("2026-12-31T15:45:00Z").toEpochMilli(), sleep.getLong("发生时间"))
        assertEquals(java.time.Instant.parse("2026-12-31T17:00:00Z").toEpochMilli(), sleep.getLong("醒来时间"))
        assertEquals(3, rows.values.single { it.getString("类型") == "换尿布" }.getInt("尿布类型"))
        assertEquals(75, rows.values.single { it.getString("类型") == "吸奶" }.getInt("吸奶量 mL"))
    }

    @Test fun structuredTrialStopsBeforeWritingIfAnExistingFixtureHasChanged() = runBlocking {
        val meal = FeishuTrialRecords.examples("DemoBase", 2027).first()
        val wrong = FeishuTrialRecords.encode(meal).put("奶粉 mL", 41)
        val client = FeishuConnection { _, _, _, operation ->
            when (operation) {
                FeishuOperation.AUTH -> auth()
                FeishuOperation.LIST_TABLES -> tablePage("小芽手记试用 2027 四类记录")
                FeishuOperation.READ -> JSONObject().put("data", JSONObject().put("has_more", false)
                    .put("items", JSONArray().put(JSONObject().put("fields", wrong))))
                else -> error("Unexpected write: $operation")
            }
        }
        assertTrue(runCatching { client.verifyStructuredTrial(config, 2027) }.exceptionOrNull() is FeishuTrialMismatch)
    }

    private fun auth() = JSONObject().put("access_token", "test-token")

    private fun tablePage(name: String, next: String? = null, id: String = "tblYear") = JSONObject().put("data", JSONObject()
        .put("has_more", next != null).put("page_token", next)
        .put("items", JSONArray().put(JSONObject().put("name", name).put("table_id", id))))
}
