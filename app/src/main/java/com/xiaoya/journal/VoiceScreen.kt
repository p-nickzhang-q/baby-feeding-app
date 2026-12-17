package com.xiaoya.journal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
    data object Listening : VoiceState
    data class Result(val transcript: String, val result: VoiceResult) : VoiceState
    data class Failed(val message: String) : VoiceState
}

private class ActiveRecognizer(val speech: SpeechRecognizer, val onDevice: Boolean)

private fun createRecognizer(context: Context, allowOnDevice: Boolean): ActiveRecognizer? {
    if (allowOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val onDevice = runCatching {
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
        }.getOrNull()
        if (onDevice != null) return ActiveRecognizer(onDevice, true)
    }
    val available = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
    if (!available) return null
    return runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()?.let { ActiveRecognizer(it, false) }
}

private fun speechErrorMessage(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_AUDIO -> "录音出错，请重试"
    SpeechRecognizer.ERROR_CLIENT -> "识别被中断，请再说一次"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "没有麦克风权限，请在系统设置里允许“小芽手记”使用麦克风"
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "系统语音识别需要联网，当前网络不可用"
    SpeechRecognizer.ERROR_NO_MATCH -> "没听清，再说一次试试"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "系统识别服务正忙，稍等一下再说"
    SpeechRecognizer.ERROR_SERVER -> "系统语音识别服务出错，请重试"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没有听到声音，再说一次"
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
        "手机上没有可用的中文语音识别，请在系统设置里下载中文离线语音包"
    else -> "语音识别失败（错误码 $code）"
}

@Composable internal fun VoiceScreen(store: LocalJournal, back: () -> Unit, snackbar: SnackbarHostState,
    save: (List<Entry>, Boolean) -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<VoiceState>(VoiceState.Listening) }
    var partial by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<ActiveRecognizer?>(null) }
    var skipOnDevice by remember { mutableStateOf(false) }

    fun startListening() {
        partial = ""
        state = VoiceState.Listening
        val holder = recognizer ?: createRecognizer(context, allowOnDevice = !skipOnDevice)?.also { recognizer = it }
        if (holder == null) {
            state = VoiceState.Failed("这台手机没有可用的语音识别服务，请返回首页手动记录。")
            return
        }
        val active = holder.speech
        active.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { partial = it }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) {
                    state = VoiceState.Failed("没听清，再说一次试试")
                    return
                }
                state = VoiceState.Result(text, parseVoiceCommand(text, System.currentTimeMillis(), store.sleeping))
            }
            override fun onError(error: Int) {
                // The built-in offline recognizer may lack a Chinese pack; fall back to the default service once.
                if (holder.onDevice && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
                    runCatching { active.destroy() }
                    recognizer = null
                    skipOnDevice = true
                    startListening()
                    return
                }
                state = VoiceState.Failed(speechErrorMessage(error))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        if (runCatching { active.startListening(intent) }.isFailure) {
            state = VoiceState.Failed("启动语音识别失败，请重试或返回首页手动记录。")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening()
        else state = VoiceState.Failed("没有麦克风权限，无法语音记录。可以返回首页手动记，或在系统设置里允许麦克风权限。")
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { recognizer?.speech?.cancel() }
            runCatching { recognizer?.speech?.destroy() }
        }
    }

    Screen(snackbar, header = { Header("语音记一笔", "先说，看清结果再保存", back) }, footer = {
        val current = state
        if (current is VoiceState.Result && current.result.entries.isNotEmpty()) {
            PrimaryAction("保存 ${current.result.entries.size} 条记录") {
                save(current.result.entries, current.result.finishesSleep)
            }
            TextButton({ startListening() }, Modifier.heightIn(min = 48.dp)) { Text("重新说") }
        } else {
            PrimaryAction("重新说") { startListening() }
        }
        Hint(when (current) {
            is VoiceState.Result -> if (current.result.entries.isEmpty()) "这次没有可保存的记录，可以换一种说法"
            else "保存前请核对类型、奶量和时间；不对就重新说"
            is VoiceState.Failed -> "也可以返回首页用下面的按钮手动记"
            else -> "说完会自动识别；没有确认前不会保存任何记录"
        })
    }) {
        when (val current = state) {
            VoiceState.Listening -> Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconBadge(R.drawable.ic_mic, warm = true)
                    Column {
                        SectionTitle("正在听…")
                        Hint("打开就能说，不用按住")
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
            is VoiceState.Failed -> Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconBadge(R.drawable.ic_notice, warm = true)
                    Column {
                        SectionTitle("没能语音识别")
                        Hint(current.message)
                    }
                }
                Hint("语音识别由手机系统提供；没有点“保存”之前不会写入任何记录。")
            }
        }
    }
}
