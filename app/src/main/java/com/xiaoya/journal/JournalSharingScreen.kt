package com.xiaoya.journal

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

// A cancelled HTTPS call may still finish before releasing its connection.
private val journalSyncLock = Mutex()
internal val sharingTitle get() = if (BuildConfig.FEISHU_TRIAL) "共享日记试用" else "家庭共享"

internal class SharingUiState {
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var requested by mutableIntStateOf(0)
    var connected by mutableStateOf(false)
}

@Composable internal fun RunJournalSharing(store: LocalJournal, status: SharingUiState, configuring: Boolean, onMerge: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java)!! }
    val network by remember(manager) { validatedNetwork(manager) }.collectAsState(initial = false)
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val latestMerge by rememberUpdatedState(onMerge)
    val target = store.sharing?.target
    SideEffect { status.connected = network }
    LaunchedEffect(target, store.sharingPaused, lifecycle == Lifecycle.State.RESUMED, network, configuring) {
        if (target == null || store.sharingPaused || !network || lifecycle != Lifecycle.State.RESUMED || configuring) return@LaunchedEffect
        val client = FeishuConnection()
        val credentials = FeishuConfigStore(context)
        while (true) {
            status.busy = true
            val requested = status.requested
            val change = store.sharingChange
            val wait = try {
                val config = withContext(Dispatchers.IO) { credentials.load() }
                if (config == null || FeishuTable.fromLink(config.link)?.baseId != target.base || config.appId != target.app) {
                    status.message = "请重新连接原飞书文件。记录仍在本机。"
                    return@LaunchedEffect
                }
                val snapshot = store.sharing ?: return@LaunchedEffect
                val before = snapshot.visible
                val remote = journalSyncLock.withLock { client.syncJournal(config, snapshot, trial = BuildConfig.FEISHU_TRIAL) }
                if (!store.mergeSharing(target, remote)) throw IOException()
                if (before != store.sharing?.visible) latestMerge()
                status.message = "上次同步成功"
                if (store.sharing?.pending.orEmpty().isEmpty()) 30_000L else 1_500L
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.message = when (e) {
                    is SharingMissingHistory, is SharingFormatError, is org.json.JSONException, is IllegalArgumentException ->
                        "飞书历史缺失或格式不一致，已停止写入。请勿清空本机记录。"
                    is SharingLimit -> "已到同步容量上限。待传记录保留在本机。"
                    is FeishuMissingScope -> "飞书应用缺少权限：${e.scope}。待传记录保留在本机。"
                    is FeishuApiError -> "飞书暂未确认同步（${e.code ?: e.status}）。待传记录保留在本机。"
                    else -> "暂未完成同步，记录仍在本机。"
                }
                30_000L
            } finally {
                status.busy = false
            }
            withTimeoutOrNull(wait) {
                snapshotFlow { status.requested != requested || store.sharingChange != change }.first { it }
            }
        }
    }
}

@Composable internal fun JournalSharingScreen(store: LocalJournal, status: SharingUiState, back: () -> Unit,
    settings: () -> Unit, resolved: () -> Unit, snackbar: SnackbarHostState) {
    val context = LocalContext.current.applicationContext
    var config by remember { mutableStateOf<FeishuConfig?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var historyCount by remember { mutableIntStateOf(0) }
    val report = rememberCoroutineScope()
    var selected by remember { mutableStateOf<Pair<String, JournalRevision>?>(null) }
    LaunchedEffect(context) { config = withContext(Dispatchers.IO) { runCatching { FeishuConfigStore(context).load() }.getOrNull() } }
    val shared = store.sharing
    val target = config?.let { c -> runCatching { SharingTarget(requireNotNull(FeishuTable.fromLink(c.link)).baseId, c.appId) }.getOrNull() }
    Screen(snackbar, header = { Header(sharingTitle, if (BuildConfig.FEISHU_TRIAL) "仅使用虚构记录" else "可选 · 飞书多维表格", back) }) {
        Panel {
            SectionTitle(when {
                store.sharingUnreadable -> "本机共享记录暂不可用"
                shared == null -> "尚未开启"
                store.sharingPaused -> "同步已暂停"
                !status.connected -> "离线 · 本机照常记录"
                status.busy -> "正在同步…"
                else -> status.message ?: "等待同步"
            })
            if (shared == null) {
                Hint("开启后，新建记录会同步到飞书。已有记录可在「立即同步」时确认补传，提醒设置不会上传。")
                status.message?.let { Hint(it) }
                PrimaryAction(if (BuildConfig.FEISHU_TRIAL) "开启试用同步" else "开启共享", target != null && !store.sharingUnreadable) { confirm = true }
            } else {
                Hint("${shared.pending.size} 项待同步 · ${shared.conflicts.size} 条待处理冲突")
                val localOnly = store.localOnlyCount
                if (localOnly > 0) Hint("另有 $localOnly 条记录仅保存在本机，可选择一起同步。")
                Hint("仅在 App 打开时同步。暂停后仍能记，恢复后会补传。")
                PrimaryAction("立即同步", !status.busy && !store.sharingPaused &&
                    (status.connected || (localOnly > 0 && target == shared.target))) {
                    if (localOnly > 0 && target == shared.target) historyCount = localOnly
                    else status.requested++
                }
                OutlinedButton({
                    if (!store.pauseSharing(!store.sharingPaused)) status.message = "未能保存暂停状态，请重试。"
                }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = controlShape, enabled = !status.busy) {
                    Text(if (store.sharingPaused) "恢复同步" else "暂停同步")
                }
            }
            TextButton(settings, Modifier.heightIn(min = 48.dp)) { Text("飞书连接设置") }
        }
        shared?.conflicts?.forEach { (id, versions) ->
            Panel {
                SectionTitle("有多个版本")
                Hint("两台设备在同步前改了同一条。选择要保留的版本。")
                versions.forEach { version ->
                    val entry = version.entry
                    val growth = version.growth
                    OutlinedButton({ selected = id to version }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = controlShape) {
                        Text(entry?.let { "${it.kind.label} · ${stamp(it.eventTime)} · ${entryDetail(it)}" +
                            if (it.note.isBlank()) "" else "\n${it.note}" }
                            ?: growth?.let { "成长 · ${it.date.monthValue}月${it.date.dayOfMonth}日 · " +
                                listOfNotNull(it.weightG?.let(::growthWeightText), it.heightMm?.let(::growthHeightText)).joinToString(" · ") +
                                if (it.note.isBlank()) "" else "\n${it.note}" }
                            ?: "已删除")
                    }
                }
            }
        }
    }
    if (confirm && target != null) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("开启共享？") },
        text = { Text(if (BuildConfig.FEISHU_TRIAL) "请使用专用测试文件，勿输入真实日记。" else
            "新建记录会上传到所选飞书文件，并读入家人的共享记录。请确认文件只共享给家人。已有日记须另行确认才会上传，提醒设置不上传。开启后，此安装绑定一个文件。") },
        confirmButton = { TextButton({
            confirm = false
            if (!store.enableSharing(target)) status.message = "开启失败，未开始同步。"
        }) { Text("确认开启") } }, dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    if (historyCount > 0 && shared != null && target == shared.target) AlertDialog(
        onDismissRequest = { historyCount = 0 },
        title = { Text("一起同步已有记录？") },
        text = { Text("这台手机还有 $historyCount 条本地记录未共享。一起同步会把它们按记录年份补传到当前飞书文件，手机上仍可查看。提醒设置不会上传。") },
        confirmButton = { TextButton({
            val count = historyCount
            historyCount = 0
            if (runCatching { store.queueLocalHistory(shared.target, count) }.getOrDefault(false)) {
                resolved()
                status.requested++
            } else report.launch { snackbar.showSnackbar("未能加入已有记录，原记录仍在本机。") }
        }) { Text("一起同步") } },
        dismissButton = { TextButton({
            historyCount = 0
            status.requested++
        }) { Text("只同步新记录") } },
    )
    selected?.let { (id, version) ->
        // Freeze the displayed set when the choice opens; a newly received branch requires a fresh decision.
        val displayed = remember(id, version.id) { shared?.conflicts?.get(id).orEmpty().map { it.id }.toSet() }
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(if (version.entry == null && version.growth == null) "确认删除这条记录？" else "保留所选版本？") },
            text = { Text("其他版本会留在飞书历史中。同步后，各设备的时间线采用这次选择。") },
            confirmButton = { TextButton({
                selected = null
                if (runCatching { store.resolveSharing(id, displayed, version.id) }.getOrDefault(false)) {
                    resolved()
                    status.requested++
                } else status.message = "版本已变化或保存失败，请重新选择。"
            }) { Text("确认") } }, dismissButton = { TextButton({ selected = null }) { Text("取消") } })
    }
}
