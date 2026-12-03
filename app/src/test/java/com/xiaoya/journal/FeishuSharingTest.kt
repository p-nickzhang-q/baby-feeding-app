package com.xiaoya.journal

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.util.UUID

class FeishuSharingTest {
    private val a = FeishuConfig("cli_deviceA", "fixture-a", "https://demo.feishu.cn/base/DemoBase?table=tblOld")
    private val b = FeishuConfig("cli_deviceB", "fixture-b", a.link)
    private val meal = Entry(UUID.randomUUID().toString(), Kind.MEAL, Instant.parse("2026-12-03T06:47:00Z").toEpochMilli(), formula = 42)

    @Test fun twoClientsShareEditsAndDeletesAcrossRolloverWithLostResponse() = runBlocking {
        val remote = SimulatedBase()
        val clientA = FeishuConnection(remote::request)
        val clientB = FeishuConnection(remote::request)
        var deviceA = JournalSharing(SharingTarget("DemoBase", a.appId)).save(meal)
        val secondPhone = FeishuConfig(a.appId, "fixture-a", a.link)
        var deviceB = JournalSharing(SharingTarget("DemoBase", secondPhone.appId))
        remote.dropNextWriteResponse = true
        assertTrue(runCatching { clientA.syncJournal(a, deviceA, 2) }.exceptionOrNull() is IOException)
        assertEquals(1, deviceA.pending.size)
        deviceA = decodeSharing(deviceA.encode())
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA, 2))
        assertTrue(deviceA.pending.isEmpty())
        assertEquals(1, remote.writes)
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB, 2))
        assertEquals(meal, deviceB.visible.single())

        deviceA = deviceA.save(meal.copy(formula = 43))
        deviceB = deviceB.delete(meal.id)
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA, 2))
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB, 2))
        assertEquals(2, deviceB.conflicts.getValue(meal.id).size)
        assertEquals(43, deviceB.visible.single().formula)
        val branches = deviceB.conflicts.getValue(meal.id)
        deviceB = deviceB.resolve(meal.id, branches.map { it.id }.toSet(), branches.single { it.entry == null }.id)
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB, 2))
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA, 2))
        assertTrue(deviceA.visible.isEmpty())
        assertTrue(deviceA.conflicts.isEmpty())
        assertTrue(deviceB.pending.isEmpty())
        assertEquals(listOf("小芽手记 2026 共享日记 v1", "小芽手记 2026 共享日记 v1-2"), remote.names)
        assertEquals(4, remote.writes)
    }

    @Test fun deniesRetargetingAndLeavesQueuedRecordWhenPublishedHistoryDisappears() = runBlocking {
        val remote = SimulatedBase()
        val client = FeishuConnection(remote::request)
        val local = JournalSharing(SharingTarget("DemoBase", a.appId)).save(meal)
        assertTrue(runCatching { client.syncJournal(b, local) }.exceptionOrNull() is SharingFormatError)
        assertEquals(0, remote.writes)
        val updated = local.merge(client.syncJournal(a, local)).save(meal.copy(formula = 45))
        remote.removeHistory()
        assertTrue(runCatching { client.syncJournal(a, updated) }.exceptionOrNull() is SharingMissingHistory)
        assertEquals(1, remote.writes)
        assertEquals(45, updated.visible.single().formula)
        assertEquals(1, updated.pending.size)
    }

    private class SimulatedBase {
        private val tables = linkedMapOf<String, Pair<String, MutableList<JSONObject>>>()
        val names get() = tables.values.map { it.first }
        var dropNextWriteResponse = false
        var writes = 0
        fun removeHistory() { tables.values.forEach { it.second.clear() } }

        fun request(uri: URI, body: JSONObject?, token: String?, operation: FeishuOperation): JSONObject {
            if (operation == FeishuOperation.AUTH) {
                assertEquals("accounts.feishu.cn", uri.host)
                return JSONObject().put("access_token", "fixture-${body!!.getString("client_id")}")
            }
            assertEquals("open.feishu.cn", uri.host)
            assertTrue(token == "fixture-cli_deviceA" || token == "fixture-cli_deviceB")
            val data = when (operation) {
                FeishuOperation.LIST_TABLES -> page(tables.map { (id, pair) -> JSONObject().put("table_id", id).put("name", pair.first) })
                FeishuOperation.CREATE_TABLE -> {
                    val id = "tblPartition${tables.size + 1}"
                    val name = body!!.getJSONObject("table").getString("name")
                    assertFalse(name in names)
                    tables[id] = name to mutableListOf()
                    JSONObject().put("table_id", id)
                }
                FeishuOperation.READ -> {
                    val rows = tables.getValue(uri.path.substringAfter("/tables/").substringBefore('/')).second
                    val id = body?.optJSONObject("filter")?.getJSONArray("conditions")?.getJSONObject(0)?.getJSONArray("value")?.getString(0)
                    val filtered = rows.filter { id == null || it.getJSONObject("fields").getString("同步版本") == id }
                    val cursor = uri.query.substringAfter("page_token=", "0").toInt()
                    page(filtered.drop(cursor).take(1), (cursor + 1).takeIf { it < filtered.size })
                }
                FeishuOperation.CREATE_RECORD -> {
                    val rows = tables.getValue(uri.path.substringAfter("/tables/").substringBefore('/')).second
                    val fields = body!!.getJSONObject("fields")
                    assertEquals("client_token=${fields.getString("同步版本")}", uri.query)
                    rows.add(body)
                    writes++
                    if (dropNextWriteResponse) {
                        dropNextWriteResponse = false
                        throw IOException("Lost fixture response")
                    }
                    JSONObject()
                }
                else -> error("Unexpected request")
            }
            return JSONObject().put("data", data)
        }

        private fun page(rows: List<JSONObject>, next: Int? = null) = JSONObject().put("items", JSONArray(rows))
            .put("has_more", next != null).put("page_token", next?.toString())
    }
}
