package com.xiaoya.journal

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.UUID

class JournalSharingTest {
    private val target = SharingTarget("TestBase", "cli_test")
    private val meal = Entry(UUID.randomUUID().toString(), Kind.MEAL, 1_800_000_000_000L, formula = 42)

    @Test fun offlineEditsSurviveRestartAndReadbackAcknowledgesOnlyMatchingRows() {
        val original = JournalSharing(target).save(meal).save(meal.copy(formula = 43))
        val saved = decodeSharing(original.encode())
        assertEquals(meal.copy(formula = 43), saved.visible.single())
        val first = saved.revisions.getValue(saved.pending.first())
        val partial = saved.merge(listOf(first))
        assertEquals(listOf(saved.pending.last()), partial.pending)
        assertEquals(43, partial.visible.single().formula)
        assertTrue(partial.merge(saved.revisions.values).pending.isEmpty())
        assertThrows(SharingFormatError::class.java) { partial.merge(listOf(first.copy(entry = meal.copy(formula = 77)))) }
    }

    @Test fun staleOfflineEditVersusDeleteKeepsBothBranchesUntilExplicitChoice() {
        val created = JournalSharing(target).save(meal)
        val remote = created.revisions.values
        val a = created.merge(remote).save(meal.copy(formula = 43))
        val b = JournalSharing(SharingTarget("TestBase", "cli_other")).merge(remote).delete(meal.id)
        val exchange = (a.revisions + b.revisions).values
        val fromA = a.merge(exchange)
        val fromB = b.merge(exchange.reversed())
        assertEquals(fromA.conflicts, fromB.conflicts)
        assertEquals(43, fromB.visible.single().formula)
        val choices = fromB.conflicts.getValue(meal.id)
        assertThrows(SharingFormatError::class.java) { fromB.resolve(meal.id, setOf(choices.first().id), choices.first().id) }
        val delete = choices.single { it.entry == null }
        val resolved = fromB.resolve(meal.id, choices.map { it.id }.toSet(), delete.id)
        assertTrue(resolved.visible.isEmpty())
        assertTrue(fromA.merge(resolved.revisions.values).conflicts.isEmpty())
        assertTrue(fromA.merge(resolved.revisions.values).visible.isEmpty())
        assertEquals(4, resolved.revisions.size)
    }

    @Test fun switchingFilesStartsWithAnEmptyQueueWithoutMutatingOldHistory() {
        val original = JournalSharing(target).save(meal).save(meal.copy(formula = 43))
        val oldEncoding = original.encode()
        val destination = SharingTarget("NewBase", target.app)
        val fresh = original.startOn(destination)
        assertEquals(destination, decodeSharing(fresh.encode()).target)
        assertTrue(fresh.pending.isEmpty())
        assertTrue(fresh.revisions.isEmpty())
        assertEquals(43, original.visible.single().formula)
        assertEquals(oldEncoding, original.encode())
        val consented = fresh.enqueueHistory(original.visible)
        assertEquals(1, consented.pending.size)
        assertEquals(meal.copy(formula = 43), consented.visible.single())
        assertFalse(original.pending.any { it in consented.pending })
        assertThrows(IllegalArgumentException::class.java) { original.startOn(target) }
    }

    @Test fun switchingFilesRequiresResolvingAllConflictBranches() {
        val created = JournalSharing(target).save(meal)
        val left = created.save(meal.copy(formula = 43))
        val right = created.save(meal.copy(formula = 44))
        val conflicted = JournalSharing(target, left.revisions + right.revisions)
        assertThrows(IllegalArgumentException::class.java) { conflicted.startOn(SharingTarget("NewBase", target.app)) }
    }

    @Test fun missingOrDuplicateRemoteHistoryNeverLooksLikeADeletion() {
        val local = JournalSharing(target).save(meal)
        val original = local.revisions.values.single()
        val acked = local.merge(listOf(original))
        assertThrows(SharingMissingHistory::class.java) { acked.merge(emptyList()) }
        assertThrows(SharingFormatError::class.java) { local.merge(listOf(original, original)) }
        val child = acked.save(meal.copy(formula = 43)).revisions.values.last()
        assertThrows(SharingMissingHistory::class.java) { local.merge(listOf(child)) }
    }

    @Test fun backdatedEditMovesToEventYearAndCloudRowsRoundTripAllKinds() {
        val sleep = Entry(UUID.randomUUID().toString(), Kind.SLEEP, Instant.parse("2026-12-31T15:45:00Z").toEpochMilli(),
            end = Instant.parse("2026-12-31T16:45:00Z").toEpochMilli())
        val lateMeal = meal.copy(time = Instant.parse("2027-01-01T12:00:00Z").toEpochMilli())
        val state = JournalSharing(target).save(sleep).save(lateMeal).save(lateMeal.copy(time = sleep.time))
            .save(Entry(UUID.randomUUID().toString(), Kind.DIAPER, sleep.time, value = 3))
            .save(Entry(UUID.randomUUID().toString(), Kind.PUMP, sleep.time, value = 75, note = "fictional"))
        assertEquals(listOf(2027, 2027, 2026, 2026, 2026), state.revisions.values.map { it.year })
        val decoded = state.revisions.values.map {
            SharingFields.read(org.json.JSONObject().put("fields", SharingFields.encode(it)), it.year)!!
        }
        assertEquals(state.revisions.values.toList(), decoded)
        assertEquals(4, JournalSharing(target).merge(decoded).visible.size)
    }

    @Test fun growthRevisionsRoundTripAndDoNotDisturbCareRecords() {
        val day = java.time.LocalDate.of(2026, 12, 10).toEpochDay().toInt()
        val measured = Growth(UUID.randomUUID().toString(), day, 6350, 685, "满月")
        val state = JournalSharing(target).save(meal).save(measured)
        val decoded = decodeSharing(state.encode())
        assertEquals(listOf(measured), decoded.visibleGrowth)
        assertEquals(listOf(meal), decoded.visible)
        assertEquals(setOf(meal.id, measured.id), decoded.heads.keys)

        val cloud = state.revisions.values.map {
            val fields = if (it.growth != null) SharingFields.encodeGrowth(it) else SharingFields.encode(it)
            val row = org.json.JSONObject().put("fields", fields)
            if (it.growth != null) SharingFields.readGrowth(row, it.year)!! else SharingFields.read(row, it.year)!!
        }
        assertEquals(state.revisions.values.toList(), cloud)
        assertEquals(measured, JournalSharing(target).merge(cloud).visibleGrowth.single())
    }

    @Test fun deletingAMeasurementLeavesItsOwnTombstoneOnly() {
        val day = java.time.LocalDate.of(2026, 12, 10).toEpochDay().toInt()
        val measured = Growth(UUID.randomUUID().toString(), day, 6350)
        val state = JournalSharing(target).save(meal).save(measured).delete(measured.id)
        assertEquals(listOf(meal), state.visible)
        assertTrue(state.visibleGrowth.isEmpty())
        assertEquals(2, state.heads.size)
        assertThrows(SharingFormatError::class.java) { JournalSharing(target).delete(measured.id) }
    }

    @Test fun backfillQueuesMeasurementsDeterministically() {
        val day = java.time.LocalDate.of(2026, 12, 10).toEpochDay().toInt()
        val measured = Growth(UUID.randomUUID().toString(), day, 6350, 685)
        val first = JournalSharing(target).enqueueHistory(emptyList(), listOf(measured))
        val again = JournalSharing(target).enqueueHistory(emptyList(), listOf(measured))
        assertEquals(first.pending, again.pending)
        assertEquals(measured, first.visibleGrowth.single())
        assertEquals(1, first.pending.size)
    }
}
