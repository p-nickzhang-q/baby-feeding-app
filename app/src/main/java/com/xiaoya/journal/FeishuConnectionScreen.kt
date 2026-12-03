package com.xiaoya.journal

import android.content.ClipData
import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

@Composable internal fun FeishuConnectionScreen(back: () -> Unit, snackbar: SnackbarHostState,
    journal: LocalJournal, onSwitch: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val window = activity?.window
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = window?.attributes?.flags?.and(flag) == flag
        if (!alreadySecure) window?.addFlags(flag)
        onDispose { if (!alreadySecure) window?.clearFlags(flag) }
    }
    val store = remember(context) { FeishuConfigStore(context.applicationContext) }
    val connection = remember { FeishuConnection() }
    val outbox = remember(store, connection) { FeishuTrialOutbox(context.applicationContext, connection) }
    val network = remember(context) { context.getSystemService(ConnectivityManager::class.java)!! }
    val connected by remember(network) { validatedNetwork(network) }.collectAsState(initial = false)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycleState == Lifecycle.State.RESUMED
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<FeishuConfig?>(null) }
    var appId by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var unreadable by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmYear by remember { mutableStateOf<Int?>(null) }
    var delivery by remember { mutableStateOf<FeishuTrialDelivery?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var readCode by rememberSaveable { mutableStateOf("") }
    var confirmProbe by remember { mutableStateOf(false) }
    var confirmStructuredYear by remember { mutableStateOf<Int?>(null) }

    fun report(text: String?, failed: Boolean = false) {
        message = text
        error = failed
    }

    LaunchedEffect(store) {
        try {
            val config = withContext(Dispatchers.IO) { store.load() }
            saved = config
            appId = config?.appId.orEmpty()
            link = config?.link.orEmpty()
            delivery = config?.let { withContext(Dispatchers.IO) { outbox.load(it) } }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            unreadable = saved == null
            report(if (unreadable) "无法解密原配置，可清除配置或重新填写并保存。" else "无法读取本机待传记录。", true)
        } finally {
            loading = false
        }
    }
    val id = appId.trim()
    val effectiveSecret = secret.trim().ifEmpty { saved?.takeIf { it.appId == id }?.secret.orEmpty() }
    val table = FeishuTable.fromLink(link)
    val bound = journal.sharing
    val switching = bound != null && table != null && bound.target.base != table.baseId
    val sameFileWrongApp = bound != null && !switching && bound.target.app != id
    val valid = Regex("cli_[A-Za-z0-9]{1,124}").matches(id) && effectiveSecret.isNotEmpty() && table != null && !sameFileWrongApp
    var switchCandidate by remember { mutableStateOf<FeishuConfig?>(null) }
    fun config() = FeishuConfig(id, effectiveSecret, link.trim())
    val queuedConfig = saved
    val hasSavedTarget = queuedConfig != null && id == queuedConfig.appId && link.trim() == queuedConfig.link && secret.isBlank()
    fun run(action: suspend () -> Unit) {
        if (loading || busy) return
        busy = true
        report(null)
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } finally {
                busy = false
            }
        }
    }

    fun reportConnectionError(e: Exception) {
        val hint = when (e) {
            is FeishuMissingScope -> {
                val permission = when (e.scope) {
                    "base:table:read" -> "获取数据表信息"
                    "base:table:create" -> "新增数据表"
                    "base:record:create" -> "新增记录"
                    else -> "根据条件搜索记录"
                }
                "请为飞书应用开通应用身份权限「$permission」（${e.scope}）并发布版本。"
            }
            is FeishuTrialTableMissing -> "找不到测试编号对应年份的试用子表。请确认两台设备配置的是同一个飞书文件。"
            is FeishuTrialMismatch -> "飞书读回的测试字段不一致或有重复记录。不会覆盖已有行。"
            is FeishuApiError -> {
                val detail = when {
                    e.status == 429 || e.status >= 500 -> "飞书暂不可用，请稍后再试。"
                    e.code == 1254100 -> "多维表格的子表或仪表盘数量已达上限。"
                    e.operation == FeishuOperation.AUTH -> "无法获取飞书令牌，请检查应用凭证与发布状态。"
                    else -> "无法访问飞书表格，请检查链接及文档应用授权。"
                }
                "$detail（${e.code ?: e.status}）"
            }
            else -> "未能确认结果，请检查网络后重试。"
        }
        report(hint, true)
    }

    val pending = delivery?.takeUnless { it.sent }
    LaunchedEffect(queuedConfig, foreground, connected, pending?.probe, retry) {
        if (!BuildConfig.FEISHU_TRIAL || queuedConfig == null || !foreground || !connected || pending == null) return@LaunchedEffect
        snapshotFlow { loading || busy }.first { !it }
        busy = true
        report(null)
        try {
            for (attempt in 0..2) {
                try {
                    delivery = withContext(Dispatchers.IO) { outbox.flush(queuedConfig) }
                    break
                } catch (e: IOException) {
                    val retryable = when (e) {
                        is FeishuTrialTableMissing, is FeishuMissingScope -> false
                        is FeishuApiError -> e.status == 429 || e.status >= 500 || e.code in setOf(1254290, 1254291)
                        else -> true
                    }
                    if (!retryable || attempt == 2) throw e
                    delay(2_000L shl attempt)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            reportConnectionError(e)
        } finally {
            busy = false
        }
    }

    Screen(snackbar, header = { Header("飞书连接", if (BuildConfig.FEISHU_TRIAL) "仅同步演示记录" else "连接家人的专用表格", back) }, footer = {
        PrimaryAction("测试读取", enabled = valid && !loading && !busy) {
            val candidate = config()
            run {
                try {
                    val count = connection.check(candidate)
                    report("读取成功：飞书返回 $count 行（可能含空白行）。未导入或上传记录。")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    reportConnectionError(e)
                }
            }
        }
    }) {
        Panel {
            SectionTitle("连接自己的多维表格")
            Hint(if (BuildConfig.FEISHU_TRIAL) "请使用只授权给测试表的自建应用。" else "两台手机填写同一套凭证和表格链接。请使用只授权给家庭日记文件的自建应用。")
            Hint("「测试读取」不会修改本地或云端记录。")
            OutlinedTextField(appId, { appId = it.take(128); report(null) }, Modifier.fillMaxWidth(),
                label = { Text("App ID") }, singleLine = true, enabled = !busy && !loading, shape = controlShape)
            OutlinedTextField(secret, { secret = it.take(256); report(null) }, Modifier.fillMaxWidth(),
                label = { Text("App Secret") }, singleLine = true, enabled = !busy && !loading, shape = controlShape,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Hint(if (saved?.appId == id) "已加密保存密钥，留空则继续使用原密钥。" else "在飞书开发者后台的「凭证与基础信息」中查看。")
            OutlinedTextField(link, { link = it.take(2048); report(null) }, Modifier.fillMaxWidth(),
                label = { Text("多维表格链接") }, singleLine = true, enabled = !busy && !loading, shape = controlShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            if (link.isNotBlank() && table == null) {
                Hint("请打开实际的数据表后复制浏览器地址，需包含 /base/ 和 table=tbl…")
            } else if (sameFileWrongApp) {
                Hint("同一文件请沿用原 App ID。可在这里更新密钥。")
            } else if (switching) {
                Hint(if (bound?.conflicts?.isNotEmpty() == true) "请先在家庭共享页处理原文件的记录冲突。"
                    else "保存后可切换到新文件。本机日记会保留，不会自动上传。")
            }
            OutlinedButton(onClick = {
                val candidate = config()
                if (switching) { switchCandidate = candidate; return@OutlinedButton }
                run {
                    val ok = withContext(Dispatchers.IO) { runCatching { store.save(candidate) }.getOrDefault(false) }
                    if (ok) {
                        delivery = null
                        saved = candidate
                        unreadable = false
                        secret = ""
                        try {
                            delivery = withContext(Dispatchers.IO) { outbox.load(candidate) }
                            report("已保存到这台手机。")
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            report("配置已保存，但无法读取本机待传记录。", true)
                        }
                    } else report("无法加密保存配置。", true)
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = valid && !loading && !busy && (!switching || bound?.conflicts?.isEmpty() == true),
                shape = controlShape) { Text("保存配置") }
            if (saved != null || unreadable) TextButton({ confirmClear = true }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text("清除本机配置")
            }
        }
        if (BuildConfig.FEISHU_TRIAL) Panel {
            SectionTitle("按年分表试验")
            Hint("沿用同一个多维表格链接。查找今年的试用子表；没有才新建，不迁移或上传记录。")
            OutlinedButton({ confirmYear = LocalDate.now().year }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = valid && !loading && !busy, shape = controlShape) { Text("准备今年的试用表") }
        }
        if (BuildConfig.FEISHU_TRIAL) Panel {
            SectionTitle("跨设备验证")
            Hint("先保存连接配置并准备年度试用表。这里仅补传一条虚构喂奶记录（奶粉 42 mL），不会上传本机日记。")
            if (pending == null) OutlinedButton({ confirmProbe = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = hasSavedTarget && !loading && !busy, shape = controlShape) {
                Text(if (delivery == null) "保存演示记录" else "保存下一条演示记录")
            }
            delivery?.let { item ->
                SectionTitle(when {
                    item.sent -> "已补传并读回"
                    !connected -> "待补传 · 等待联网"
                    busy -> "正在补传…"
                    else -> "待补传"
                })
                Hint("发送编号：${item.probe.code}")
                if (!item.sent) OutlinedButton({ retry++ }, Modifier.heightIn(min = 48.dp),
                    enabled = connected && !busy, shape = controlShape) { Text("重试补传") }
                if (item.sent) TextButton({
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("测试编号", item.probe.code))
                }, Modifier.heightIn(min = 48.dp)) { Text("复制测试编号") }
            }
            OutlinedTextField(readCode, { readCode = it.take(64); report(null) }, Modifier.fillMaxWidth(),
                label = { Text("另一台设备的测试编号") }, singleLine = true, enabled = !loading && !busy,
                shape = controlShape, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            val probe = FeishuProbe.parse(readCode)
            OutlinedButton({
                val candidate = config()
                if (probe != null) run {
                    try {
                        val record = connection.readProbe(candidate, probe)
                        if (record == null) report("未找到此编号的演示记录，请确认发送端已写入。", true)
                        else report("读到演示记录：$record。未导入本机日记。")
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        reportConnectionError(e)
                    }
                }
            }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = valid && probe != null && !loading && !busy,
                shape = controlShape) { Text("读取演示记录") }
        }
        if (BuildConfig.FEISHU_TRIAL) Panel {
            SectionTitle("四类记录验证")
            Hint("在独立试用子表中写入并核对四条虚构样本，不读取本机日记。再次验证只补写缺少的样本。")
            OutlinedButton({ confirmStructuredYear = LocalDate.now().year }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = hasSavedTarget && connected && !loading && !busy, shape = controlShape) {
                Text("验证四类测试记录")
            }
        }
        if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Panel { Text(it, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) } }
        Hint("密钥加密保存在本机，仅用于直接连接飞书官方接口。两台手机使用同一密钥时，无法只撤销其中一台；设备遗失后请轮换密钥。")
    }
    confirmYear?.let { year ->
        val name = feishuTrialTableName(year)
        AlertDialog(onDismissRequest = { confirmYear = null }, title = { Text("准备年度试用表？") },
            text = { Text("请确认链接指向专用测试表格。若里面没有「$name」，将新建该子表，不修改任何已有子表或记录。") },
            confirmButton = { TextButton({
                confirmYear = null
                val candidate = config()
                run {
                    try {
                        val result = connection.prepareTrialYear(candidate, year)
                        val status = if (result.created) "已创建" else "已找到"
                        report("$status「${result.name}」。原链接不变，未同步记录。")
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        reportConnectionError(e)
                    }
                }
            }, enabled = valid && !busy && !loading) { Text("继续") } },
            dismissButton = { TextButton({ confirmYear = null }) { Text("取消") } })
    }
    if (confirmProbe) AlertDialog(onDismissRequest = { confirmProbe = false }, title = { Text("保存虚构演示记录？") },
        text = { Text("先存到本机。联网且打开本页面时，App 会把这条虚构记录补传到已保存的飞书试用表。") },
        confirmButton = { TextButton({
            confirmProbe = false
            val destination = queuedConfig ?: return@TextButton
            run {
                try {
                    val year = LocalDate.now().year
                    delivery = withContext(Dispatchers.IO) { outbox.enqueue(destination, year) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    report("无法保存演示记录，未上传。", true)
                }
            }
        }, enabled = hasSavedTarget && !busy && !loading) { Text("确认保存") } },
        dismissButton = { TextButton({ confirmProbe = false }) { Text("取消") } })
    confirmStructuredYear?.let { year ->
        AlertDialog(onDismissRequest = { confirmStructuredYear = null }, title = { Text("验证四类测试记录？") },
            text = { Text("仅在已保存的飞书文件里创建或复用「${FeishuTrialRecords.tableName(year)}」，写入缺少的虚构样本并逐项核对。不会读取本机日记，也不会改动旧表。") },
            confirmButton = { TextButton({
                confirmStructuredYear = null
                val candidate = queuedConfig ?: return@TextButton
                run {
                    try {
                        val count = connection.verifyStructuredTrial(candidate, year)
                        report("四类记录验证通过：$count 条虚构记录的字段一致。")
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        reportConnectionError(e)
                    }
                }
            }, enabled = hasSavedTarget && connected && !busy && !loading) { Text("确认验证") } },
            dismissButton = { TextButton({ confirmStructuredYear = null }) { Text("取消") } })
    }
    switchCandidate?.let { candidate ->
        AlertDialog(onDismissRequest = { switchCandidate = null }, title = { Text("更换共享文件？") },
            text = { Text("本机日记和提醒保留，旧表不改动。旧同步队列不会转发到新表；新文件同步默认暂停，已有记录仍须另行确认补传。") },
            confirmButton = { TextButton({
                switchCandidate = null
                val from = bound?.target ?: return@TextButton
                val destination = FeishuTable.fromLink(candidate.link) ?: return@TextButton
                run {
                    try {
                        connection.checkSwitchDestination(candidate)
                        val encrypted = withContext(Dispatchers.IO) { store.encrypt(candidate) }
                        val to = SharingTarget(destination.baseId, candidate.appId)
                        if (journal.switchSharing(from, to, encrypted)) {
                            saved = candidate
                            secret = ""
                            unreadable = false
                            delivery = null
                            onSwitch()
                            report("已更换共享文件。同步已暂停，请返回家庭共享页继续。")
                        } else report("未能更换共享文件，原配置未切换。", true)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        reportConnectionError(e)
                    }
                }
            }) { Text("确认更换") } }, dismissButton = { TextButton({ switchCandidate = null }) { Text("取消") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("清除飞书配置？") },
        text = { Text("只清除这台手机上的连接凭证，不会解绑或删除记录。重新填写原文件和应用的凭证后可继续补传。") },
        confirmButton = { TextButton({
            confirmClear = false
            run {
                val ok = withContext(Dispatchers.IO) { runCatching { store.clear() }.getOrDefault(false) }
                if (ok) {
                    saved = null
                    unreadable = false
                    appId = ""
                    secret = ""
                    link = ""
                    delivery = null
                    readCode = ""
                    report("已清除本机配置。")
                } else report("清除失败，请重试。", true)
            }
        }) { Text("清除") } }, dismissButton = { TextButton({ confirmClear = false }) { Text("取消") } })
}

internal fun validatedNetwork(manager: ConnectivityManager) = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
    }
    manager.registerDefaultNetworkCallback(callback)
    trySend(Unit)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.map {
    val caps = manager.getNetworkCapabilities(manager.activeNetwork)
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
