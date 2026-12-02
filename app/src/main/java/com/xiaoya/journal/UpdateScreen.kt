package com.xiaoya.journal

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun UpdateScreen(back: () -> Unit, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val updater = remember { AppUpdater() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var release by remember { mutableStateOf<UpdateRelease?>(null) }
    val next = release
    val apk = next?.apkUrl

    fun openInBrowser(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            message = "无法打开下载链接，请确认手机已安装浏览器。"
        } catch (_: SecurityException) {
            message = "系统阻止了打开下载链接。"
        }
    }

    Screen(snackbar, header = { Header("版本更新", "小芽手记", back) }, footer = {
        PrimaryAction(if (checked || message != null) "重新检查" else "检查更新", enabled = !busy) {
            busy = true
            checked = false
            release = null
            message = null
            scope.launch {
                try {
                    release = updater.check()
                    checked = true
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    message = "暂时查不到公开版本。请稍后重试，或前往 GitHub 查看。"
                } finally {
                    busy = false
                }
            }
        }
    }) {
        Panel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_version)
                Column { Hint("当前版本"); SectionTitle("v${updater.installedVersion}") }
            }
        }
        if (busy) Panel {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Hint("正在检查更新…")
        }
        if (checked && next == null) Panel { SectionTitle("已是最新版本") }
        if (next != null) Panel {
            SectionTitle("新版本 v${next.versionName}")
            next.apkSize?.let { Hint("安装包 ${(it - 1) / (1024 * 1024) + 1} MB") }
            if (next.notes.isNotBlank()) Text(next.notes, style = MaterialTheme.typography.bodyMedium)
            if (apk != null) {
                Hint("加速线路由第三方转发公开 APK。下载后请用系统安装器覆盖更新，系统会校验签名。")
                OutlinedButton(onClick = { openInBrowser(UpdateLinks.primary(apk)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = controlShape) { Text("国内加速下载") }
                TextButton(onClick = { openInBrowser(UpdateLinks.backup(apk)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("国内加速 · 备用线路") }
            } else Hint("该版本暂未找到安装包，可到 GitHub 查看发布详情。")
        }
        message?.let { Panel { Text(it, color = MaterialTheme.colorScheme.error) } }
        TextButton(onClick = { openInBrowser(next?.pageUrl ?: UpdateLinks.LATEST_PAGE) },
            modifier = Modifier.heightIn(min = 48.dp)) { Text(if (apk != null) "GitHub 原站下载" else "查看 GitHub 发布") }
    }
}
