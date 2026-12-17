package com.xiaoya.journal

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

private sealed interface VoiceState {
    data object Preparing : VoiceState
    data object Listening : VoiceState
    data class Result(val transcript: String, val result: VoiceResult) : VoiceState
    data class Failed(val message: String) : VoiceState
}

@Composable internal fun VoiceScreen(store: LocalJournal, back: () -> Unit, snackbar: SnackbarHostState,
    save: (List<Entry>, Boolean) -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<VoiceState>(VoiceState.Preparing) }
    var prepareMessage by remember { mutableStateOf("正在准备离线识别模型") }
    var partial by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    val engine = remember { OfflineSpeechEngine(context) }

    fun begin() {
        partial = ""
        prepareMessage = "正在准备离线识别模型"
        state = VoiceState.Preparing
        engine.start(
            onStage = { prepareMessage = it },
            onReady = { if (state is VoiceState.Preparing) state = VoiceState.Listening },
            onPartial = { partial = it },
            onResult = { text -> state = VoiceState.Result(text, parseVoiceCommand(text, System.currentTimeMillis(), store.sleeping)) },
            onError = { message -> state = VoiceState.Failed(message) },
        )
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin()
        else state = VoiceState.Failed("没有麦克风权限，无法语音记录。可以返回首页手动记，或在系统设置里允许麦克风权限。")
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin()
        } else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    DisposableEffect(Unit) { onDispose { engine.release() } }

    Screen(snackbar, header = { Header("语音记一笔", "离线识别，看清结果再保存", back) }, footer = {
        val current = state
        when {
            current is VoiceState.Result && current.result.entries.isNotEmpty() -> {
                PrimaryAction("保存 ${current.result.entries.size} 条记录") {
                    save(current.result.entries, current.result.finishesSleep)
                }
                TextButton({ begin() }, Modifier.heightIn(min = 48.dp)) { Text("重新说") }
            }
            current is VoiceState.Listening -> {
                PrimaryAction("我说完了") { engine.stop() }
                TextButton({ begin() }, Modifier.heightIn(min = 48.dp)) { Text("重来") }
            }
            current is VoiceState.Preparing -> {
                Hint("正在准备内置的离线语音模型，请稍候…")
            }
            else -> PrimaryAction("重新说") { begin() }
        }
        Hint(when (current) {
            is VoiceState.Result -> if (current.result.entries.isEmpty()) "这次没有可保存的记录，可以换一种说法"
            else "保存前请核对类型、奶量和时间；不对就重新说"
            is VoiceState.Listening -> "说完会自动识别；一直没反应就点“我说完了”"
            is VoiceState.Preparing -> "模型内置在 App 里，只在手机上识别，不联网"
            is VoiceState.Failed -> "也可以返回首页用下面的按钮手动记"
        })
    }) {
        when (val current = state) {
            VoiceState.Preparing -> Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconBadge(R.drawable.ic_mic, warm = true)
                    Column {
                        SectionTitle("准备离线识别…")
                        Hint(prepareMessage)
                    }
                }
                Hint("语音在手机本地识别，不需要联网，也不会把录音发出去。首次使用会解压内置的中文小模型，需要几秒钟。")
            }
            VoiceState.Listening -> Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconBadge(R.drawable.ic_mic, warm = true)
                    Column {
                        SectionTitle("正在听…")
                        Hint("说完会自动识别，不用按住；说完点“我说完了”也可以")
                    }
                }
                if (partial.isNotBlank()) Text(partial, fontWeight = FontWeight.Medium)
                Hint("比如：“喂了 60 毫升奶粉”“亲喂 15 分钟”“睡了 1 小时”“拉了”“吸奶 60 毫升”")
            }
            is VoiceState.Result -> {
                Panel {
                    Hint("听到")
                    Text(current.transcript, fontWeight = FontWeight.Medium)
                }
                if (current.result.entries.isNotEmpty()) {
                    SectionTitle("将保存 ${current.result.entries.size} 条")
                    current.result.entries.forEach { entry ->
                        Panel {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                KindBadge(entry.kind)
                                Column(Modifier.weight(1f)) {
                                    Text(if (entry.kind == Kind.MEAL) mealTitle(entry) else entry.kind.label,
                                        fontWeight = FontWeight.Bold)
                                    Hint(entryDetail(entry))
                                }
                                Hint(if (entry.kind == Kind.SLEEP) "${clock(entry.time)}–${clock(entry.end)}" else clock(entry.time))
                            }
                        }
                    }
                }
                current.result.issues.forEach { Panel { Hint(it) } }
            }
            is VoiceState.Failed -> {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconBadge(R.drawable.ic_notice, warm = true)
                        Column {
                            SectionTitle("没能语音识别")
                            Hint(current.message)
                        }
                    }
                    Hint("离线识别用的是内置中文小模型，安静环境、靠近手机说效果更好；没听清可以换一种说法再试。")
                }
                Panel {
                    SectionTitle("也可以打字，用同样的解析")
                    OutlinedTextField(typed, { typed = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text("比如：喂了 60 毫升奶粉") }, shape = controlShape, singleLine = true)
                    PrimaryAction("解析这句话", typed.isNotBlank()) {
                        state = VoiceState.Result(typed.trim(), parseVoiceCommand(typed.trim(), System.currentTimeMillis(), store.sleeping))
                    }
                }
            }
        }
    }
}
