package com.xiaoya.journal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable internal fun SleepScreen(store: LocalJournal, row: Entry?, now: Long,
    back: () -> Unit, remove: (() -> Unit)?, snackbar: SnackbarHostState, save: (Entry, Boolean) -> Unit, show: (String) -> Unit) {
    val start = store.sleeping
    val context = LocalContext.current
    var cancelStart by rememberSaveable { mutableLongStateOf(0) }
    val nextTime = now
    var manual by rememberSaveable { mutableStateOf(row != null) }
    var from by rememberSaveable { mutableLongStateOf(row?.time ?: nextTime - 30 * 60_000) }
    var end by rememberSaveable { mutableLongStateOf(row?.end ?: nextTime) }
    var note by rememberSaveable { mutableStateOf(row?.note.orEmpty()) }
    var customStart by rememberSaveable { mutableStateOf(false) }
    var timerFrom by rememberSaveable { mutableLongStateOf(now) }
    val last = store.entries.latest(Kind.SLEEP)
    val conflict = if (manual) overlappingSleep(store.entries, from, end, row?.id)
        else if (start > 0) overlappingSleep(store.entries, start, now) else null
    fun sleepRange(entry: Entry) = "${stamp(entry.time)} — ${stamp(entry.end)}"
    val valid = if (manual) from < end && end <= now && isRecordableSleep(from, end)
        else start != 0L || !customStart || canBeginSleep(store.entries, timerFrom, now)
    Screen(snackbar, header={Header(if(row==null) "记睡眠" else "编辑睡眠","入睡和醒来，各记一次时间",back,{RemoveAction(remove)})},footer={
        PrimaryAction(if(manual) "保存睡眠记录" else if(start==0L) "宝宝睡了" else "宝宝醒了",valid) {
            val actual = System.currentTimeMillis()
            if (!manual && start == 0L) {
                if (!store.beginSleep(if (customStart) timerFrom else actual, actual)) show("无法开始计时，请检查入睡时间或已有睡眠记录")
                else Reminders.sync(context, store)
            } else {
                val begin = if(manual) from else start
                val finish = if(manual) end else actual
                val overlap = overlappingSleep(store.entries, begin, finish, row?.id)
                if (finish<=begin || finish>actual) show("请检查入睡和醒来时间")
                else if (overlap != null) show("与已保存睡眠重叠：${sleepRange(overlap)}。请核对记录，或取消本次计时。")
                else if (manual && start!=0L && finish>start) show("与 ${stamp(start)} 开始的本机计时重叠，请先核对或取消计时")
                else if (!isRecordableSleep(begin, finish)) {
                    if (!manual && start > 0 && store.cancelSleep(start)) {
                        Reminders.sync(context, store)
                        back()
                        show("睡眠不足 15 分钟，未记录")
                    } else show("睡眠不足 15 分钟，未记录")
                }
                else save(Entry(row?.id ?: UUID.randomUUID().toString(),Kind.SLEEP,begin,end=finish,note=note.trim()),!manual)
            }
        }
        Hint(if (!valid) {
                if (manual) if (from < end && end <= now && !isRecordableSleep(from, end)) "睡眠不足 15 分钟，不记录"
                    else "醒来时间须晚于入睡，且不能晚于现在"
                else "入睡时间不能晚于现在，也不能与已记录睡眠重叠"
            }
            else if(manual) "睡眠间隔从实际醒来时间起算；不足 15 分钟不记录"
            else if(start==0L) "可从现在开始，也可指定实际入睡时间"
            else if(!isRecordableSleep(start, now)) "已睡不足 15 分钟，醒来不会记录"
            else "点一下结束计时并保存")
    }) {
        Hero(Kind.SLEEP,if(start==0L) "睡眠计时" else "正在睡",elapsedText(if(start==0L) 0 else ((now-start)/1000).coerceAtLeast(0)),
            if(start==0L) "可选实际入睡时间，补上已睡的时长" else "${stamp(start)} 入睡 · 退出页面仍会计时",true)
        if (row==null) Panel {
            SectionTitle("记录方式")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Choice("实时计时",!manual,Modifier.weight(1f)) { manual=false }
                Choice("手动补记",manual,Modifier.weight(1f)) { manual=true }
            }
            Hint(if(manual) "填写实际入睡和醒来的日期与时间" else "手动补记不会中断当前计时")
        }
        if(manual) {
            TimeRow("入睡时间",from,now) { from=it }
            TimeRow("醒来时间",end,now) { end=it }
        } else if (start == 0L) {
            Panel {
                SectionTitle("从什么时候开始？")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice("现在入睡", !customStart, Modifier.weight(1f)) { customStart = false }
                    Choice("指定入睡时间", customStart, Modifier.weight(1f)) { customStart = true }
                }
                Hint("已经睡了一会儿也可以开始计时，不必等醒来再补记。")
            }
            if (customStart) TimeRow("实际入睡时间", timerFrom, now) { timerFrom = it }
        }
        if (row == null && start > 0) {
            TextButton({ cancelStart = start }, Modifier.heightIn(min = 48.dp)) { Text("取消本次睡眠计时") }
            Hint("误点入睡可以取消，不保存睡眠记录。计时期间暂停睡眠提醒。")
        }
        if (conflict != null) Panel {
            SectionTitle("与已保存睡眠重叠")
            Text(sleepRange(conflict))
            Hint("请返回时间线核对这条记录。若是同一觉，请先取消多余计时，再编辑原记录；不会自动覆盖或删除。")
        }
        Notes(note) { note=it }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconBadge(Kind.SLEEP.iconRes)
                Column {
                    Hint("上一次睡眠")
                    SectionTitle(last?.let { "${sleepRange(it)} · ${sleepSummary((it.end - it.time) / 1000)}" } ?: "暂无记录")
                }
            }
        }
    }
    if (cancelStart > 0) AlertDialog(
        onDismissRequest = { cancelStart = 0 },
        title = { Text("取消本次睡眠计时？") },
        text = { Text("本次已计时的时长不会保存，不生成睡眠记录。已有日记不受影响，睡眠提醒将按原规则恢复。") },
        confirmButton = { TextButton({
            val expected = cancelStart
            cancelStart = 0
            if (store.cancelSleep(expected)) {
                Reminders.sync(context, store)
                back()
                show("已取消睡眠计时，未保存记录")
            } else show("取消失败，计时可能已变化，请重试")
        }) { Text("确认取消") } },
        dismissButton = { TextButton({ cancelStart = 0 }) { Text("继续计时") } },
    )
}

@Composable internal fun DiaperScreen(store: LocalJournal, row: Entry?, now: Long,
    back: () -> Unit, remove: (() -> Unit)?, snackbar: SnackbarHostState, save: (Entry) -> Unit) {
    var time by rememberSaveable { mutableLongStateOf(row?.time ?: now) }
    var type by rememberSaveable { mutableIntStateOf(row?.value ?: 0) }
    var note by rememberSaveable { mutableStateOf(row?.note.orEmpty()) }
    val last=store.entries.latest(Kind.DIAPER)
    val age=last?.let { (now-it.time).coerceAtLeast(0)/60_000 }
    Screen(snackbar,header={Header(if(row==null)"换尿布" else "编辑尿布记录","简单记，细节按需填",back,{RemoveAction(remove)})},footer={
        PrimaryAction("保存尿布记录",type in 1..3 && time<=now) {
            save(Entry(row?.id ?: UUID.randomUUID().toString(),Kind.DIAPER,time,value=type,note=note.trim()))
        }
        Hint(if(time>now) "更换时间不能晚于现在" else if(type==0) "先选择尿布类型" else "${diaperLabel(type)}算 1 次更换")
    }) {
        Hero(Kind.DIAPER,"距上次换尿布",when { age==null -> "暂无记录"; age<60 -> "$age"; else -> secondsText(age*60) },
            last?.let { "${stamp(it.time)} · ${diaperLabel(it.value)}" } ?: "记录后就能在这里看到",unit=if(age!=null && age<60) "分钟" else "")
        TimeRow("更换时间",time,now) {time=it}
        SectionTitle("尿布里有什么？")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("尿" to R.drawable.ic_drop, "便" to R.drawable.ic_diaper, "都有" to R.drawable.ic_drop_pair)
                .forEachIndexed { index, (label, icon) ->
                    val selected = type == index + 1
                    OutlinedButton(onClick = { type = index + 1 }, modifier = Modifier.weight(1f).heightIn(min = 72.dp),
                        shape = controlShape, contentPadding = PaddingValues(4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        ), border = androidx.compose.foundation.BorderStroke(1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LineIcon(icon)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (selected) LineIcon(R.drawable.ic_check, size = 14.dp)
                                Text(label)
                            }
                        }
                    }
                }
        }
        Notes(note) { note=it }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LineIcon(R.drawable.ic_clock, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Hint("间隔提醒从最后一次实际更换起算。")
        }
    }
}

@Composable internal fun PumpScreen(store: LocalJournal, row: Entry?, now: Long,
    back: () -> Unit, remove: (() -> Unit)?, snackbar: SnackbarHostState, save: (Entry) -> Unit, reminders: () -> Unit) {
    val id = rememberSaveable { row?.id ?: UUID.randomUUID().toString() }
    var time by rememberSaveable { mutableLongStateOf(row?.time ?: now) }
    var amount by rememberSaveable { mutableStateOf(row?.value?.takeIf { it>0 }?.toString().orEmpty()) }
    var note by rememberSaveable { mutableStateOf(row?.note.orEmpty()) }
    val entry=Entry(id,Kind.PUMP,time,value=amount.toIntOrNull() ?: 0,note=note.trim())
    val rule = store.rules.getValue(Kind.PUMP)
    val before=store.next(Kind.PUMP,now)
    val after=schedule(rule,Kind.PUMP,store.entries.filterNot { it.id==id } + entry,now,zone)
    val last = store.entries.latest(Kind.PUMP)
    Screen(snackbar,header={Header(if(row==null)"记吸奶" else "编辑吸奶","记录自己吸出的奶量",back,{RemoveAction(remove)})},footer={
        PrimaryAction("保存吸奶记录",time<=now && (amount.isBlank() || entry.value in 1..2000)) { save(entry) }
        Hint(if(time>now) "实际吸奶时间不能晚于现在" else if(amount.isNotBlank() && entry.value !in 1..2000) "奶量请输入 1–2000 mL" else "只记吸奶，不新增喂奶次数")
    }) {
        Hero(Kind.PUMP,"上一次吸奶",last?.let{clock(it.time)} ?: "暂无记录",last?.let { "${stamp(it.time)} · ${entryDetail(it)}" } ?: "吸出的奶和宝宝喝下的奶分开记")
        TimeRow("实际吸奶时间",time,now) {time=it}
        Panel { NumberInput("吸出奶量（选填）",amount,{amount=it},suffix="mL"); Hint("不计入宝宝奶量") }
        Notes(note) { note=it }
        Panel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconBadge(R.drawable.ic_bell)
                Column(Modifier.weight(1f)) {
                    Hint("保存后的吸奶提醒")
                    SectionTitle(when {
                        rule.mode==Mode.OFF -> "未设置提醒"
                        before.time==after.time -> if(after.time==0L) "等待起算记录" else "${stamp(after.time)} · 不变"
                        after.state==Due.DUE -> "已到提醒时间"
                        before.time==0L -> stamp(after.time)
                        else -> "${stamp(before.time)} → ${stamp(after.time)}"
                    })
                    Hint(when {
                        rule.mode==Mode.OFF -> "可在提醒设置中开启"
                        rule.mode==Mode.FIXED -> "固定时刻不随记录变化"
                        before.time==after.time -> "这条记录不改变最新起算时间"
                        else -> "按最近一次实际亲喂或吸奶时间起算"
                    })
                }
                IconButton(onClick = reminders) { LineIcon(R.drawable.ic_next, "吸奶提醒设置") }
            }
        }
    }
}
