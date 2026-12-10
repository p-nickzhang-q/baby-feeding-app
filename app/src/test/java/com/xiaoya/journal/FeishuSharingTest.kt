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

    @Test fun growthKeepsItsOwnAnnualTableAndReadsBackExactly() = runBlocking {
        val remote = SimulatedBase()
        val client = FeishuConnection(remote::request)
        val measured = Growth(UUID.randomUUID().toString(), java.time.LocalDate.of(2026, 12, 10).toEpochDay().toInt(), 6350, 685, "满月体检")
        var device = JournalSharing(SharingTarget("DemoBase", a.appId)).save(measured)
        device = device.merge(client.syncJournal(a, device))
        assertTrue(device.pending.isEmpty())
        assertEquals(listOf(measured), device.visibleGrowth)
        assertTrue(device.visible.isEmpty())
        assertTrue(remote.names.any { it == "小芽手记 2026 成长 v1" })
        assertFalse(remote.names.any { it.contains("共享日记") })

        // A care record still lands in the diary table, so the two families stay separate.
        device = device.save(meal)
        device = device.merge(client.syncJournal(a, device))
        assertTrue(device.pending.isEmpty())
        assertEquals(meal, device.visible.single())
        assertTrue(remote.names.any { it == "小芽手记 2026 共享日记 v1" })
    }

    @Test fun growthRevisionIsRejectedWhenItCannotBeStoredFaithfully() {
        val id = UUID.randomUUID().toString()
        val day = java.time.LocalDate.of(2026, 12, 10).toEpochDay().toInt()
        assertTrue(runCatching { JournalRevision("00000000-0000-4000-9000-000000000001", id, 2026, emptySet(), null,
            Growth(id, day, 100, null)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { JournalRevision("00000000-0000-4000-9000-000000000002", id, 2026, emptySet(), null,
            Growth(id, day, null, null)) }.exceptionOrNull() is IllegalArgumentException)
        // The stored year has to be the measurement's own year.
        assertTrue(runCatching { JournalRevision("00000000-0000-4000-9000-000000000003", id, 2025, emptySet(), null,
            Growth(id, day, 6350)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun twoClientsShareEditsAndDeletesAcrossRolloverWithLostResponse() = runBlocking {
        val remote = SimulatedBase(tableCapacity = 2)
        val clientA = FeishuConnection(remote::request)
        val clientB = FeishuConnection(remote::request)
        var deviceA = JournalSharing(SharingTarget("DemoBase", a.appId)).save(meal)
        val secondPhone = FeishuConfig(a.appId, "fixture-a", a.link)
        var deviceB = JournalSharing(SharingTarget("DemoBase", secondPhone.appId))
        remote.dropNextWriteResponse = true
        assertTrue(runCatching { clientA.syncJournal(a, deviceA) }.exceptionOrNull() is IOException)
        assertEquals(1, deviceA.pending.size)
        deviceA = decodeSharing(deviceA.encode())
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA))
        assertTrue(deviceA.pending.isEmpty())
        assertEquals(1, remote.writes)
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB))
        assertEquals(meal, deviceB.visible.single())

        deviceA = deviceA.save(meal.copy(formula = 43))
        deviceB = deviceB.delete(meal.id)
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA))
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB))
        assertEquals(2, deviceB.conflicts.getValue(meal.id).size)
        assertEquals(43, deviceB.visible.single().formula)
        val branches = deviceB.conflicts.getValue(meal.id)
        deviceB = deviceB.resolve(meal.id, branches.map { it.id }.toSet(), branches.single { it.entry == null }.id)
        deviceB = deviceB.merge(clientB.syncJournal(secondPhone, deviceB))
        deviceA = deviceA.merge(clientA.syncJournal(a, deviceA))
        assertTrue(deviceA.visible.isEmpty())
        assertTrue(deviceA.conflicts.isEmpty())
        assertTrue(deviceB.pending.isEmpty())
        assertEquals(listOf("小芽手记 2026 共享日记 v1", "小芽手记 2026 共享日记 v1-2"), remote.names)
        assertEquals(4, remote.writes)
        assertEquals(1, remote.fullResponses)
    }

    @Test fun legacyRecordsBackfillIntoOriginalYearsAfterRestartAndLostResponse() = runBlocking {
        val remote = SimulatedBase()
        val sender = FeishuConnection(remote::request)
        val receiver = FeishuConnection(remote::request)
        val target = SharingTarget("DemoBase", a.appId)
        val backdated = Entry(UUID.randomUUID().toString(), Kind.PUMP, Instant.parse("2025-01-01T05:00:00Z").toEpochMilli(),
            value = 65, note = "旧记录\n🍼")
        val offline = JournalSharing(target).enqueueHistory(listOf(meal, backdated))
        var device = decodeSharing(offline.encode())
        assertEquals(setOf(meal, backdated), device.visible.toSet())
        assertEquals(2, device.pending.size)
        assertEquals(offline.pending, device.enqueueHistory(listOf(meal, backdated)).pending)
        remote.dropNextWriteResponse = true
        assertTrue(runCatching { sender.syncJournal(a, device) }.exceptionOrNull() is IOException)
        device = decodeSharing(device.encode())
        device = device.merge(sender.syncJournal(a, device))
        assertTrue(device.pending.isEmpty())
        assertEquals(2, remote.writes)
        assertEquals(setOf("小芽手记 2025 共享日记 v1", "小芽手记 2026 共享日记 v1"), remote.names.toSet())

        // A second phone with the same copied legacy record should not upload it again.
        val other = JournalSharing(target).enqueueHistory(listOf(backdated))
        val received = other.merge(receiver.syncJournal(a, other))
        assertEquals(setOf(meal, backdated), received.visible.toSet())
        assertTrue(received.pending.isEmpty())
        assertTrue(received.conflicts.isEmpty())
        assertEquals(2, remote.writes)
        assertTrue(device.enqueueHistory(listOf(meal)).pending.isEmpty())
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

    @Test fun fullFeishuTableAtTwentyThousandRevisionsCanStillRollOver() = runBlocking {
        val remote = SimulatedBase(tableCapacity = 20_000)
        val client = FeishuConnection(remote::request)
        val target = SharingTarget("DemoBase", a.appId)
        remote.seedYear(2026, 19_999, meal)
        val first = JournalSharing(target).save(meal)
        val synced = first.merge(client.syncJournal(a, first))
        assertEquals(20_000, synced.visible.size)
        assertEquals(listOf("小芽手记 2026 共享日记 v1"), remote.names)
        assertEquals(0, remote.fullResponses)

        val next = synced.save(meal.copy(formula = 43))
        val rolled = next.merge(client.syncJournal(a, next))
        assertEquals(43, rolled.visible.single { it.id == meal.id }.formula)
        assertTrue(rolled.pending.isEmpty())
        assertEquals(listOf("小芽手记 2026 共享日记 v1", "小芽手记 2026 共享日记 v1-2"), remote.names)
        assertEquals(1, remote.fullResponses)
    }

    @Test fun nonCapacityFailureNeverCreatesAContinuationTable() = runBlocking {
        val remote = SimulatedBase()
        val client = FeishuConnection(remote::request)
        val first = JournalSharing(SharingTarget("DemoBase", a.appId)).save(meal)
        val next = first.merge(client.syncJournal(a, first)).save(meal.copy(formula = 43))
        remote.writeError = 1254291
        val error = runCatching { client.syncJournal(a, next) }.exceptionOrNull() as FeishuApiError
        assertEquals(1254291, error.code)
        assertEquals(listOf("小芽手记 2026 共享日记 v1"), remote.names)
        assertEquals(1, next.pending.size)
    }

    private class SimulatedBase(private val tableCapacity: Int = Int.MAX_VALUE) {
        private val tables = linkedMapOf<String, Pair<String, MutableList<JSONObject>>>()
        val names get() = tables.values.map { it.first }
        var dropNextWriteResponse = false
        var writeError: Int? = null
        var fullResponses = 0
        var writes = 0
        fun removeHistory() { tables.values.forEach { it.second.clear() } }

        fun seedYear(year: Int, count: Int, template: Entry) {
            val rows = MutableList(count) { index ->
                val entry = template.copy(id = "00000000-0000-4000-8000-${index.toString(16).padStart(12, '0')}")
                val id = "00000000-0000-4000-9000-${index.toString(16).padStart(12, '0')}"
                JSONObject().put("fields", SharingFields.encode(JournalRevision(id, entry.id, year, emptySet(), entry)))
            }
            tables["tblPartition1"] = "小芽手记 $year 共享日记 v1" to rows
        }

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
                    val filtered = if (id == null) rows else rows.filter { it.getJSONObject("fields").getString("同步版本") == id }
                    val cursor = uri.query.substringAfter("page_token=", "0").toInt()
                    val end = minOf(cursor + 50, filtered.size)
                    page(filtered.subList(cursor, end), end.takeIf { it < filtered.size })
                }
                FeishuOperation.CREATE_RECORD -> {
                    val rows = tables.getValue(uri.path.substringAfter("/tables/").substringBefore('/')).second
                    val fields = body!!.getJSONObject("fields")
                    assertEquals("client_token=${fields.getString("同步版本")}", uri.query)
                    writeError?.let { throw FeishuApiError(operation, 200, it) }
                    if (rows.size >= tableCapacity) {
                        fullResponses++
                        throw FeishuApiError(operation, 200, 1254103)
                    }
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
