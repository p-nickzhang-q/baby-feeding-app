package com.xiaoya.journal

import android.Manifest
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.ZoneId

@Composable internal fun ReminderScreen(store: LocalJournal, kind: Kind, select: (Kind) -> Unit, now: Long, zone: ZoneId,
    refresh: Int, back: () -> Unit, snackbar: SnackbarHostState, save: (Kind, Rule) -> Unit) = key(kind) {
    val context = LocalContext.current
    val saved = store.rules.getValue(kind)
    var mode by rememberSaveable { mutableStateOf(saved.mode.name) }
    var minutes by rememberSaveable { mutableStateOf(saved.minutes.toString()) }
    var fixed by rememberSaveable { mutableIntStateOf(saved.fixedMinute) }
    var days by rememberSaveable { mutableIntStateOf(saved.weekdays) }
    var initial by rememberSaveable { mutableLongStateOf(saved.initial) }
    var exact by rememberSaveable { mutableStateOf(saved.exact) }
    var canNotify by remember(refresh) { mutableStateOf(Reminders.canNotify(context)) }
    val canExact = remember(refresh) { Reminders.canExact(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = Reminders.canNotify(context)
        Reminders.sync(context, store)
    }
    val activeMode = Mode.valueOf(mode)
    val intervalValid = (minutes.toIntOrNull() ?: 0) in 1..1440
    val valid = when (activeMode) { Mode.OFF -> true; Mode.FIXED -> days != 0; Mode.INTERVAL -> intervalValid && initial <= now }
    val draft = Rule(activeMode, minutes.toIntOrNull()?.takeIf { it in 1..1440 } ?: saved.minutes, fixed, days, initial, exact)
    val paused = activeMode != Mode.OFF && sleepReminderSuppressed(kind, store.sleeping)
    val next = if (valid) schedule(draft, kind, store.entries, now, zone, store.sleeping) else Schedule(Due.WAITING)
    val basis = if (valid) schedule(draft, kind, store.entries, now, zone).basis else null
    val status = when {
        !valid -> "请检查提醒设置"
        next.state == Due.OFF -> "未开启"
        paused -> "睡眠中"
        next.state == Due.WAITING -> "等待记录"
        next.state == Due.DUE -> "已到时间"
        else -> clock(next.time)
    }
    Screen(snackbar,header={ Header("${kind.label}提醒", "按你的计划提醒", back) },footer={
        PrimaryAction("保存提醒设置",valid) { save(kind,draft) }
        Hint(if (draft != saved) "修改仅作预览，保存后生效" else "间隔由你设置，不是护理建议")
    }) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Kind.entries.forEach { option ->
                val selected = option == kind
                ReminderOption(option.label, selected, Modifier.weight(1f),
                    Modifier.selectable(selected, role = Role.RadioButton) { if (!selected) select(option) })
            }
        }
        Hero(Kind.PUMP,"下次${kind.label}提醒",status,when {
            paused -> "暂停睡眠提醒，醒来保存或取消计时后恢复"
            next.time != 0L -> stamp(next.time)
            activeMode == Mode.INTERVAL && valid -> "还没有可用于起算的记录"
            else -> "可选择固定时刻或按记录间隔"
        })
        if (basis != null && !paused) Panel {
            SectionTitle("提醒从哪里起算？")
            val event = when (basis.kind) { Kind.MEAL -> if(kind == Kind.PUMP) "亲喂" else "喂奶"; Kind.SLEEP -> "醒来"; else -> basis.kind.label }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineIcon(R.drawable.ic_clock, tint = MaterialTheme.colorScheme.primary)
                Text("${stamp(basis.eventTime)} $event + ${draft.minutes} 分钟")
            }
        }
        Panel {
            SectionTitle("提醒规则")
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(Mode.OFF to "关闭", Mode.FIXED to "固定时刻", Mode.INTERVAL to "按记录间隔").forEach { (choice, label) ->
                    val selected = choice == activeMode
                    val width = when (choice) { Mode.OFF -> 0.75f; Mode.FIXED -> 1.15f; Mode.INTERVAL -> 1.4f }
                    ReminderOption(label, selected, Modifier.weight(width),
                        Modifier.selectable(selected, role = Role.RadioButton) { mode = choice.name })
                }
            }
            if (activeMode == Mode.FIXED) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("提醒时间",Modifier.weight(1f))
                    Choice(fixedClock(fixed),false) { TimePickerDialog(context,{ _,h,m -> fixed=h*60+m },fixed/60,fixed%60,true).show() }
                }
                Hint(if (days == 0) "请至少选择一天" else "每周重复 · ${if (days == 127) "每天" else "已选 ${Integer.bitCount(days)} 天"}")
                WeekdayPicker(days) { days = it }
            } else if (activeMode == Mode.INTERVAL) {
                NumberInput("提醒间隔",minutes,{ minutes=it },suffix="分钟")
                Hint(when(kind) {
                    Kind.PUMP -> "亲喂或吸奶后重新起算。只记瓶喂不会重置吸奶提醒。"
                    Kind.SLEEP -> "从最近一次醒来起算。"
                    Kind.MEAL -> "从最近一顿喂奶的实际时间起算。"
                    Kind.DIAPER -> "从最近一次实际更换时间起算。"
                })
                Hint("提醒时间对齐到显示分钟的 00 秒，原始记录时间不变。")
                if (!intervalValid) Hint("请输入 1–1440 分钟。")
                if (basis == null) {
                    if (initial == 0L) TextButton({ initial=System.currentTimeMillis() }) { Text("没有历史记录，从现在起算") }
                    else {
                        TimeRow("初始起算时间",initial,now) { initial=it }
                        TextButton({ initial=0 }) { Text("清除起算时间，等待第一条记录") }
                    }
                }
            }
        }
        if (activeMode != Mode.OFF) Panel {
            SectionTitle("系统通知")
            if (!canNotify) {
                Hint("系统通知未开启。你仍可在 App 内查看提醒时间。")
                TextButton({
                    val requested = context.getSharedPreferences("notifications",0).getBoolean("asked",false)
                    if (Build.VERSION.SDK_INT >= 33 && !requested) {
                        context.getSharedPreferences("notifications",0).edit().putBoolean("asked",true).apply()
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
                }) { Text("去开启通知") }
            } else Hint("已开启 · 到时间时发送普通系统通知")
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("准点提醒",Modifier.weight(1f))
                Switch(exact,{ exact=it })
            }
            if (exact && !canExact) {
                Hint("精确闹钟权限未开启，将使用普通提醒，通知可能延迟。")
                if (Build.VERSION.SDK_INT >= 31) TextButton({
                    runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${context.packageName}"))) }
                }) { Text("开启精确闹钟权限") }
            } else if (!exact) Hint("普通提醒可能受系统省电影响而延迟。")
        }
        BackgroundReminderGuide()
    }
}

@Composable private fun ReminderOption(label: String, selected: Boolean, modifier: Modifier, interaction: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier, shape = controlShape,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outline),
        color = if (selected) colors.primaryContainer else colors.surface,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
    ) {
        Box(Modifier.heightIn(min = 48.dp).then(interaction).padding(horizontal = 2.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center) {
            Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable private fun WeekdayPicker(days: Int, onChange: (Int) -> Unit) {
    val labels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (start in listOf(0, 4)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (index in start until minOf(start + 4, labels.size)) {
                    val bit = 1 shl index
                    val selected = days and bit != 0
                    ReminderOption(labels[index], selected, Modifier.weight(1f),
                        Modifier.toggleable(selected, role = Role.Checkbox) { onChange(days xor bit) })
                }
                if (start == 4) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable private fun BackgroundReminderGuide() {
    val context = LocalContext.current
    val brands = remember { listOf(Build.MANUFACTURER, Build.BRAND) }
    val isVivo = brands.any { it.equals("vivo", true) || it.equals("iqoo", true) }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var autoStartDirectFailed by rememberSaveable { mutableStateOf(false) }
    var settingsError by rememberSaveable { mutableStateOf<String?>(null) }
    fun openSettings(intent: Intent, fallback: String) {
        settingsError = try {
            context.startActivity(intent)
            null
        } catch (_: ActivityNotFoundException) {
            fallback
        } catch (_: SecurityException) {
            fallback
        }
    }
    OutlinedCard(
        onClick = { settingsError = null; showGuide = true },
        modifier = Modifier.fillMaxWidth(), shape = cardShape,
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(R.drawable.ic_info)
            Column(Modifier.weight(1f)) {
                SectionTitle("后台提醒设置")
                Hint("退出后没收到通知？检查手机的后台运行设置。")
            }
            LineIcon(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (showGuide) AlertDialog(
        onDismissRequest = { showGuide = false },
        title = { Text("后台提醒设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionTitle("1. 允许后台运行")
                    if (isVivo) {
                        Hint("找到「小芽手记」，选择「允许后台高耗电」或「允许后台运行」。")
                        OutlinedButton(onClick = {
                            openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                "无法直达。请在手机设置中搜索「后台耗电管理」。")
                        }, modifier = Modifier.heightIn(min = 48.dp), shape = controlShape) { Text("打开后台耗电管理") }
                    } else {
                        Hint("在「小芽手记」的应用信息中找到「电池」或「耗电管理」，如果后台用电被限制，可改为允许后台运行。")
                        OutlinedButton(onClick = {
                            openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)),
                                "无法打开应用信息。请在手机设置的应用管理中查找「小芽手记」。")
                        }, modifier = Modifier.heightIn(min = 48.dp), shape = controlShape) { Text("打开应用信息") }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionTitle("2. 自启动管理")
                    if (isVivo && !autoStartDirectFailed) {
                        Hint("如果列表中有「小芽手记」，打开它的开关。")
                        OutlinedButton(onClick = {
                            openSettings(Intent("com.iqoo.secure.BGSTARTUPMANAGER").setPackage("com.vivo.permissionmanager"),
                                "无法直达，已改用系统设置入口。")
                            autoStartDirectFailed = settingsError != null
                        }, modifier = Modifier.heightIn(min = 48.dp), shape = controlShape) { Text("打开自启动管理") }
                    } else {
                        Hint("在系统设置中搜索「自启动」或「应用启动管理」。如果列表中有「小芽手记」，可开启自启动；没有这一项就跳过。")
                        OutlinedButton(onClick = {
                            openSettings(Intent(Settings.ACTION_SETTINGS), "请手动打开手机设置，搜索「自启动」。")
                        }, modifier = Modifier.heightIn(min = 48.dp), shape = controlShape) { Text("打开系统设置") }
                    }
                }
                settingsError?.let { Hint(it) }
                Hint("选项名称随系统版本而异，允许后台运行可能增加耗电。")
                Hint("这些设置不能保证划掉最近任务后仍会提醒。建议用返回键或回到桌面退出；如果 App 被系统停止，需重新打开才能恢复提醒。")
            }
        },
        confirmButton = {
            TextButton({ showGuide = false }, Modifier.heightIn(min = 48.dp)) { Text("关闭") }
        }
    )
}
