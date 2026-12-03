package com.xiaoya.journal

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class FeishuTrialOutboxTest {
    private val config = FeishuConfig("cli_demo", "demo-only", "https://demo.feishu.cn/base/DemoBase?table=tblOld")
    private val storage = mutableMapOf<String, String>()

    @Test fun pendingSurvivesRestartAndRetriesTheSameProbeAfterAnUncertainWrite() = runBlocking {
        val attempts = mutableListOf<FeishuProbe>()
        fun outbox() = FeishuTrialOutbox(storage::get, ::write) { _, probe ->
            attempts += probe
            if (attempts.size == 1) throw IOException("Connection lost after request")
        }
        val saved = outbox().enqueue(config, 2026)
        assertFalse(saved.sent)
        assertTrue(attempts.isEmpty())
        assertEquals(saved, outbox().load(config))
        assertTrue(runCatching { outbox().flush(config) }.exceptionOrNull() is IOException)
        assertEquals(saved, outbox().enqueue(config, 2027))
        val sent = saved.copy(sent = true)
        assertEquals(sent, outbox().flush(config))
        assertEquals(sent, outbox().flush(config))
        assertEquals(listOf(saved.probe, saved.probe), attempts)
        assertTrue(storage.values.none { it.contains(config.secret) })
    }

    @Test fun pendingWorkDoesNotFollowAChangedDestination() = runBlocking {
        val anotherBase = FeishuConfig(config.appId, config.secret, "https://demo.feishu.cn/base/OtherBase?table=tblOld")
        val anotherView = FeishuConfig(config.appId, config.secret, "https://demo.feishu.cn/base/DemoBase?table=tblView")
        val anotherApp = FeishuConfig("cli_other", config.secret, config.link)
        val outbox = FeishuTrialOutbox(storage::get, ::write) { _, _ -> error("Unexpected send") }
        val saved = outbox.enqueue(config, 2026)
        assertNull(outbox.flush(anotherBase))
        assertNull(outbox.flush(anotherApp))
        assertEquals(saved, outbox.load(anotherView))
    }

    @Test fun failedLocalWriteDoesNotEnqueueOrSend() = runBlocking {
        val outbox = FeishuTrialOutbox(storage::get, { _, _ -> false }) { _, _ -> error("Unexpected send") }
        assertTrue(runCatching { outbox.enqueue(config, 2026) }.exceptionOrNull() is IOException)
        assertNull(outbox.flush(config))
    }

    private fun write(key: String, value: String): Boolean {
        storage[key] = value
        return true
    }
}
