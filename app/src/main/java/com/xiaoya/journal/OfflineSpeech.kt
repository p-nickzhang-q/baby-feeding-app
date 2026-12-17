package com.xiaoya.journal

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.math.sqrt

internal const val VOICE_MODEL_DIR = "vosk-model-small-cn-0.22"
private const val VOICE_SAMPLE_RATE = 16000

/** Vosk returns word-separated JSON like {"text":"喂 了 六十 毫升"}; our parser wants one string without spaces. */
internal fun voskText(json: String): String = runCatching {
    val obj = JSONObject(json)
    obj.optString("text").ifEmpty { obj.optString("partial") }.filterNot { it.isWhitespace() }
}.getOrDefault("")

/** Decide when the user has stopped talking, without relying on a system engine's own endpointer. */
internal class SpeechEndpointer(private val silenceMs: Long = 1500, private val maxMs: Long = 15000,
                                private val noSpeechMs: Long = 8000) {
    private var beginAt = 0L
    private var voiceAt = 0L
    private var threshold = 500f

    fun start(now: Long) {
        beginAt = now
        voiceAt = 0L
        threshold = 500f
    }

    /** Returns true once the utterance should be closed. */
    fun feed(rms: Float, now: Long): Boolean {
        if (voiceAt == 0L && now - beginAt < 300) {
            // calibrate the first moments of room noise
            threshold = maxOf(350f, minOf(2500f, rms * 2.5f))
        }
        if (rms > threshold) voiceAt = now
        val silenceEnd = voiceAt != 0L && now - voiceAt >= silenceMs
        val neverSpoke = voiceAt == 0L && now - beginAt >= noSpeechMs
        val tooLong = now - beginAt >= maxMs
        return silenceEnd || neverSpoke || tooLong
    }

    val heardVoice: Boolean get() = voiceAt != 0L
}

internal class OfflineSpeechEngine(private val context: Context) {
    private class RunControl {
        @Volatile var stop = false
        @Volatile var cancelled = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var current: RunControl? = null
    private var model: Model? = null

    fun start(onStage: (String) -> Unit, onReady: () -> Unit, onPartial: (String) -> Unit,
              onResult: (String) -> Unit, onError: (String) -> Unit) {
        cancelCurrent()
        val control = RunControl()
        current = control
        job = CoroutineScope(Dispatchers.IO).launch {
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val loaded = model ?: loadModel { message -> main.post { onStage(message) } }.also { model = it }
                if (control.cancelled) return@launch
                main.post { onReady() }
                val text = capture(loaded, control) { partial -> main.post { onPartial(partial) } }
                if (control.cancelled) return@launch
                if (text.isBlank()) main.post { onError("没有听清，再说一次试试") }
                else main.post { onResult(text) }
            } catch (error: Throwable) {
                if (!control.cancelled) main.post { onError(describe(error)) }
            }
        }
    }

    /** Ask the capture loop to close the utterance now and return whatever was recognised. */
    fun stop() {
        current?.stop = true
    }

    private fun cancelCurrent() {
        val control = current
        if (control != null) {
            control.stop = true
            control.cancelled = true
        }
        job?.cancel()
        job = null
        current = null
    }

    fun cancel() {
        cancelCurrent()
    }

    fun release() {
        val previous = job
        cancelCurrent()
        val loaded = model
        model = null
        if (previous != null && previous.isActive) {
            // The capture loop may still be inside a blocking read; free native memory after it exits.
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { previous.join() }
                runCatching { loaded?.close() }
            }
        } else runCatching { loaded?.close() }
    }

    private fun loadModel(onStage: (String) -> Unit): Model {
        val target = File(context.filesDir, VOICE_MODEL_DIR)
        if (!File(target, "am/final.mdl").exists()) {
            onStage("正在准备离线识别模型（首次约需几秒）")
            extractModel(target)
        }
        onStage("正在加载离线识别模型")
        return Model(target.absolutePath)
    }

    private fun extractModel(target: File) {
        val tmp = File(target.parentFile, "$VOICE_MODEL_DIR.tmp")
        if (tmp.exists()) tmp.deleteRecursively()
        if (!tmp.mkdirs()) error("无法创建模型目录")
        context.assets.open("$VOICE_MODEL_DIR.zip").use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.removePrefix("$VOICE_MODEL_DIR/")
                    if (entry.isDirectory || name == entry.name || name.isEmpty()) continue
                    val out = File(tmp, name)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        if (!File(tmp, "am/final.mdl").exists()) {
            tmp.deleteRecursively()
            error("离线识别模型解压不完整")
        }
        if (target.exists()) target.deleteRecursively()
        if (!tmp.renameTo(target)) {
            tmp.deleteRecursively()
            error("离线识别模型保存失败")
        }
    }

    // VoiceScreen requests RECORD_AUDIO and only starts capture after it is granted.
    @SuppressLint("MissingPermission")
    private fun capture(loaded: Model, control: RunControl, onPartial: (String) -> Unit): String {
        val minBuffer = AudioRecord.getMinBufferSize(VOICE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VOICE_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, 4096))
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("无法使用麦克风录音")
        }
        val recognizer = Recognizer(loaded, VOICE_SAMPLE_RATE.toFloat())
        val endpointer = SpeechEndpointer()
        val buffer = ShortArray(1600)
        try {
            recorder.startRecording()
            endpointer.start(SystemClock.elapsedRealtime())
            var finalText = ""
            var lastPartial = ""
            while (!control.stop && !control.cancelled) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read < 0) break else continue
                }
                if (recognizer.acceptWaveForm(buffer, read)) {
                    val text = voskText(recognizer.result)
                    if (text.isNotBlank()) {
                        finalText = text
                        break
                    }
                    recognizer.reset()
                } else {
                    val partial = voskText(recognizer.partialResult)
                    if (partial.isNotBlank() && partial != lastPartial) {
                        lastPartial = partial
                        onPartial(partial)
                    }
                }
                var sum = 0.0
                for (i in 0 until read) sum += buffer[i].toDouble() * buffer[i]
                val rms = sqrt(sum / read).toFloat()
                if (endpointer.feed(rms, SystemClock.elapsedRealtime())) break
            }
            if (finalText.isBlank()) finalText = voskText(recognizer.finalResult).ifBlank { lastPartial }
            return finalText
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            runCatching { recognizer.close() }
        }
    }

    private fun describe(error: Throwable): String = when {
        error is SecurityException -> "没有麦克风权限，请在系统设置里允许录音"
        error is UnsatisfiedLinkError || error.cause is UnsatisfiedLinkError || error is ExceptionInInitializerError ->
            "这台手机的处理器架构不支持内置语音识别（需要 64 位 ARM）"
        error is OutOfMemoryError -> "内存不足，无法加载离线识别模型"
        error.message != null -> error.message!!
        else -> "离线识别启动失败：${error.javaClass.simpleName}"
    }
}
