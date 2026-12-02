package com.xiaoya.journal

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    val next = if (valid) schedule(draft, kind, store.entries, now, zone) else Schedule(Due.WAITING)
    val status = when {
        !valid -> "请检查提醒设置"
        next.state == Due.OFF -> "未开启"
        next.state == Due.WAITING -> "等待记录"
        next.state == Due.DUE -> "已到时间"
        else -> clock(next.time)
    }
    val basis = next.basis
    Screen(snackbar,header={ Header("${kind.label}提醒", "按你的计划提醒", back) },footer={
        PrimaryAction("保存提醒设置",valid) { save(kind,draft) }
        Hint(if (draft != saved) "修改仅作预览，保存后生效" else "间隔由你设置，不是护理建议")
    }) {
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Kind.entries.forEach { Choice(it.label,it==kind,Modifier.weight(1f)) { select(it) } }
        }
        Hero(Kind.PUMP,"下次${kind.label}提醒",status,when {
            next.time != 0L -> stamp(next.time)
            activeMode == Mode.INTERVAL && valid -> "还没有可用于起算的记录"
            else -> "可选择固定时刻或按记录间隔"
        })
        if (basis != null) Panel {
            SectionTitle("提醒从哪里起算？")
            val event = when (basis.kind) { Kind.MEAL -> if(kind == Kind.PUMP) "亲喂" else "喂奶"; Kind.SLEEP -> "醒来"; else -> basis.kind.label }
            Text("${stamp(basis.eventTime)} $event + ${draft.minutes} 分钟")
        }
        Panel {
            SectionTitle("提醒规则")
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                listOf(Mode.OFF to "关闭", Mode.FIXED to "固定时刻", Mode.INTERVAL to "按记录间隔").forEach { (choice,label) ->
                    Choice(label,choice==activeMode,Modifier.weight(if(choice==Mode.INTERVAL) 1.25f else 1f)) { mode=choice.name }
                }
            }
            if (activeMode == Mode.FIXED) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("提醒时间",Modifier.weight(1f))
                    Choice(fixedClock(fixed),false) { TimePickerDialog(context,{ _,h,m -> fixed=h*60+m },fixed/60,fixed%60,true).show() }
                }
                Hint("重复日期 · 至少选择一天")
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    "一二三四五六日".forEachIndexed { index,label ->
                        val bit=1 shl index
                        Choice(label.toString(),days and bit != 0,Modifier.weight(1f)) { days=days xor bit }
                    }
                }
            } else if (activeMode == Mode.INTERVAL) {
                NumberInput("提醒间隔",minutes,{ minutes=it },suffix="分钟")
                Hint(when(kind) {
                    Kind.PUMP -> "亲喂或吸奶后重新起算。只记瓶喂不会重置吸奶提醒。"
                    Kind.SLEEP -> "从最近一次醒来起算。"
                    Kind.MEAL -> "从最近一顿喂奶的实际时间起算。"
                    Kind.DIAPER -> "从最近一次实际更换时间起算。"
                })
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
    }
}
