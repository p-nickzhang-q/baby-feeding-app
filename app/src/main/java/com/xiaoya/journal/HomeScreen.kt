package com.xiaoya.journal

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

@Composable internal fun HomeScreen(store: LocalJournal, day: LocalDate, today: LocalDate, zone: ZoneId, now: Long,
    snackbar: SnackbarHostState, chooseDay: (LocalDate) -> Unit, open: (Kind, Entry?) -> Unit,
    reminders: () -> Unit, settings: () -> Unit, routine: () -> Unit, voice: () -> Unit,
    sharing: (() -> Unit)? = null, sharingLabel: String? = null) {
    val context = LocalContext.current
    val data = store.entries
    val total = remember(data,day,zone) { totals(data,day,zone) }
    val start = startOf(day,zone)
    val end = startOf(day.plusDays(1),zone)
    val rows = remember(data,start,end) { data.filter { it.overlaps(start,end) }.sortedByDescending(Entry::eventTime) }
    Screen(snackbar, header={
        Row(Modifier.fillMaxWidth().padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_sprout),null,Modifier.size(36.dp),tint=androidx.compose.ui.graphics.Color.Unspecified)
            Header("宝宝日记", if (BuildConfig.FEISHU_TRIAL) "飞书试用 · 仅虚构数据" else "小芽手记", action = {
                TextButton(reminders, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(8.dp)) {
                    LineIcon(R.drawable.ic_bell)
                    Spacer(Modifier.width(4.dp))
                    Text("提醒")
                }
                IconButton(onClick = settings) { LineIcon(R.drawable.ic_settings, "设置") }
            })
        }
    },footer={
        QuickRecordActions(sleeping = store.sleeping != 0L) { open(it, null) }
    }) {
        RecentCareCards(data, store.sleeping, now)
        OutlinedButton(voice, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = controlShape) {
            LineIcon(R.drawable.ic_mic)
            Spacer(Modifier.width(8.dp))
            Text("语音记一笔")
        }
        if (sharing != null && sharingLabel != null) TextButton(sharing, Modifier.heightIn(min = 48.dp)) {
            Text(sharingLabel)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f).heightIn(min=48.dp).clickable(onClickLabel="选择记录日期") {
                DatePickerDialog(context,{ _,y,m,d -> chooseDay(LocalDate.of(y,m+1,d)) },day.year,day.monthValue-1,day.dayOfMonth)
                    .apply { datePicker.maxDate=now }.show()
            }.padding(vertical=4.dp),verticalArrangement=Arrangement.Center) {
                SectionTitle(when(day) { today -> "今天"; today.minusDays(1) -> "昨天"; else -> "历史记录" })
                val year = if (day.year != today.year) "${day.year}年" else ""
                Hint("$year${day.monthValue}月${day.dayOfMonth}日 · 周${"一二三四五六日"[day.dayOfWeek.value-1]}")
            }
            if (day < today) TextButton({chooseDay(today)}, contentPadding=PaddingValues(horizontal=4.dp)) { Text("回今天") }
            OutlinedButton({chooseDay(day.minusDays(1))},Modifier.size(48.dp),shape=controlShape,contentPadding=PaddingValues(0.dp)) {
                LineIcon(R.drawable.ic_previous, "前一天")
            }
            OutlinedButton({chooseDay(day.plusDays(1))},Modifier.size(48.dp),enabled=day<today,shape=controlShape,contentPadding=PaddingValues(0.dp)) {
                LineIcon(R.drawable.ic_next, "后一天")
            }
        }
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("喂奶", "${total.meals} 次", Modifier.weight(1f))
                Stat("亲喂", sleepSummary(total.nursing), Modifier.weight(1f))
                Stat("瓶喂", "${total.breast + total.formula} mL", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("尿布", "${total.diapers} 次", Modifier.weight(1f))
                Stat("睡眠", sleepSummary(total.sleep), Modifier.weight(2f))
            }
            if(total.breast+total.formula>0) Hint("瓶喂：母乳 ${total.breast} mL · 奶粉 ${total.formula} mL")
        }
        OutlinedButton(routine, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = controlShape) {
            LineIcon(R.drawable.ic_clock)
            Spacer(Modifier.width(8.dp))
            Text("日常规律 · 24 小时作息图")
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) { SectionTitle("记录时间线"); Hint("${rows.size} 条") }
        if (rows.isEmpty()) Panel { Hint("这天还没有记录。") }
        rows.forEach { entry ->
            Row(Modifier.fillMaxWidth().heightIn(min=60.dp).clickable { open(entry.kind, entry) }.padding(vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                KindBadge(entry.kind)
                Column(Modifier.weight(1f)) {
                    Text(if(entry.kind==Kind.MEAL) mealTitle(entry) else entry.kind.label,fontWeight=FontWeight.Bold)
                    Hint(entryDetail(entry))
                    if(entry.note.isNotBlank()) Hint(entry.note)
                }
                Column(horizontalAlignment=Alignment.End) { Hint(if(entry.eventTime>=end) "次日 ${clock(entry.eventTime)}" else clock(entry.eventTime)); if(day==today && entry.eventTime<=now) Hint(relative(entry.eventTime,now)) }
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outline)
        }
    }
}
private val recentCarePages = listOf(Kind.MEAL, Kind.SLEEP, Kind.DIAPER)

@Composable private fun RecentCareCards(entries: List<Entry>, sleeping: Long, now: Long) {
    val pager = rememberPagerState { recentCarePages.size }
    val latest = remember(entries) { recentCarePages.associateWith(entries::latest) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(), pageSpacing = 8.dp) { index ->
            val kind = recentCarePages[index]
            val last = latest[kind]
            val timing = recentCareTiming(kind, last, sleeping, now)
            val age = timing.minutes
            val title = when (kind) {
                Kind.MEAL -> "距上次喂奶"
                Kind.SLEEP -> if (timing.sleeping) "正在睡 · 已睡" else "距上次醒来"
                Kind.DIAPER -> "距上次换尿布"
                Kind.PUMP -> error("Pumping is not a recent care page")
            }
            val detail = when (kind) {
                Kind.MEAL -> last?.let { "${stamp(it.time)} · ${mealTitle(it)}" } ?: "点「记喂奶」添加第一顿"
                Kind.SLEEP -> if (timing.sleeping) "${stamp(sleeping)} 入睡 · 醒来后记得保存"
                    else last?.let { "${stamp(it.end)} 醒来 · 睡了 ${secondsText((it.end - it.time) / 1000)}" }
                        ?: "点「记睡眠」添加记录"
                Kind.DIAPER -> last?.let { "${stamp(it.time)} · ${diaperLabel(it.value)}" } ?: "点「换尿布」添加记录"
                Kind.PUMP -> error("Pumping is not a recent care page")
            }
            val (value, unit) = when {
                age == null -> "暂无记录" to ""
                age < 60 -> age.toString() to "分钟"
                age < 24 * 60 -> (age / 60).toString() to "小时 ${age % 60} 分"
                else -> (age / (24 * 60)).toString() to "天 ${age / 60 % 24} 小时"
            }
            Hero(kind, title, value, detail, strong = true, unit = unit)
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recentCarePages.forEachIndexed { index, kind ->
                val selected = pager.currentPage == index
                val colors = MaterialTheme.colorScheme
                Surface(Modifier.weight(1f), shape = controlShape,
                    color = if (selected) colors.primaryContainer else colors.background,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant) {
                    Box(Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.Tab) {
                        if (!selected) scope.launch { pager.animateScrollToPage(index) }
                    }.padding(horizontal = 4.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(if (kind == Kind.DIAPER) "尿布" else kind.label, style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Hint(label)
    }
}
internal fun mealTitle(e: Entry): String = when {
    listOf(e.nursing>0,e.breast>0,e.formula>0).count { it }>1 -> "混合喂养"
    e.nursing>0 -> "亲喂"
    e.breast>0 -> "母乳瓶喂"
    else -> "奶粉"
}
internal fun diaperLabel(value: Int) = when(value) { 1->"尿"; 2->"便"; else->"尿 + 便" }
internal fun entryDetail(e: Entry): String = when(e.kind) {
    Kind.MEAL -> listOfNotNull(e.nursing.takeIf { it>0 }?.let { "亲喂 ${secondsText(it)}" },
        e.breast.takeIf { it>0 }?.let { "母乳 $it mL" },e.formula.takeIf { it>0 }?.let { "奶粉 $it mL" }).joinToString(" · ")
    Kind.SLEEP -> {
        val crosses=timeOf(e.time).toLocalDate()!=timeOf(e.end).toLocalDate()
        "${if(crosses) stamp(e.time) else clock(e.time)} – ${if(crosses) stamp(e.end) else clock(e.end)} · ${secondsText((e.end-e.time)/1000)}"
    }
    Kind.DIAPER -> diaperLabel(e.value)
    Kind.PUMP -> if(e.value>0) "吸出 ${e.value} mL" else "未填写奶量"
}
