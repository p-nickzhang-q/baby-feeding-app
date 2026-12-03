package com.xiaoya.journal

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

internal data class FeishuTrialDelivery(val probe: FeishuProbe, val sent: Boolean = false)

internal class FeishuTrialOutbox(
    private val read: (String) -> String?,
    private val write: (String, String) -> Boolean,
    private val send: suspend (FeishuConfig, FeishuProbe) -> Unit,
) {
    constructor(context: Context, connection: FeishuConnection) : this(
        File(context.noBackupFilesDir, "feishu_trial_outbox"), connection,
    )

    private constructor(dir: File, connection: FeishuConnection) : this(
        { key ->
            val file = AtomicFile(File(dir, key))
            try { file.readFully().toString(Charsets.UTF_8) }
            catch (e: FileNotFoundException) { if (file.baseFile.exists()) throw e else null }
        },
        { key, value ->
            val file = AtomicFile(File(dir, key))
            val stream = file.startWrite()
            try {
                stream.write(value.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
                file.finishWrite(stream)
            } catch (e: IOException) {
                file.failWrite(stream)
                throw e
            }
            file.readFully().toString(Charsets.UTF_8) == value
        },
        connection::writeProbe,
    )

    suspend fun load(config: FeishuConfig): FeishuTrialDelivery? = lock.withLock { readDelivery(config) }

    private fun readDelivery(config: FeishuConfig): FeishuTrialDelivery? = read(key(config))?.let { encoded ->
        val json = JSONObject(encoded)
        FeishuTrialDelivery(requireNotNull(FeishuProbe.parse(json.getString("code"))), json.getBoolean("sent"))
    }

    suspend fun enqueue(config: FeishuConfig, year: Int): FeishuTrialDelivery = lock.withLock {
        readDelivery(config)?.takeUnless { it.sent }
            ?: save(config, FeishuTrialDelivery(FeishuProbe(year, UUID.randomUUID())))
    }

    suspend fun flush(config: FeishuConfig): FeishuTrialDelivery? = lock.withLock {
        val delivery = readDelivery(config) ?: return@withLock null
        if (delivery.sent) return@withLock delivery
        send(config, delivery.probe)
        save(config, delivery.copy(sent = true))
    }

    private fun save(config: FeishuConfig, delivery: FeishuTrialDelivery): FeishuTrialDelivery {
        val encoded = JSONObject().put("code", delivery.probe.code).put("sent", delivery.sent).toString()
        if (!write(key(config), encoded)) throw IOException()
        return delivery
    }

    // Never redirect pending work when the app or Base changes. Other views of the same Base share a slot.
    private fun key(config: FeishuConfig): String {
        require(Regex("cli_[A-Za-z0-9]{1,124}").matches(config.appId))
        val base = requireNotNull(FeishuTable.fromLink(config.link)).baseId
        return "${config.appId}-$base.json"
    }

    private companion object {
        // A connection screen can be recreated while its previous write finishes.
        val lock = Mutex()
    }
}
