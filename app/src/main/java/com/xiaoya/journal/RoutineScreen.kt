package com.xiaoya.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.ZoneId

@Composable internal fun RoutineScreen(store: LocalJournal, selected: LocalDate, today: LocalDate, now: Long,
    zone: ZoneId, chooseDay: (LocalDate) -> Unit, open: (Kind, Entry) -> Unit, back: () -> Unit,
    snackbar: SnackbarHostState) {
    var count by rememberSaveable { mutableIntStateOf(7) }
    var endDate by rememberSaveable { mutableStateOf(selected.toString()) }
    val end = LocalDate.parse(endDate)
    val days = remember(end, count) { (count - 1 downTo 0).map { end.minusDays(it.toLong()) } }
    val entries = store.entries
    val marks = remember(entries, days, zone, now / 60_000, store.sleeping) {
        routineMarks(entries, days, zone, now, store.sleeping)
    }
    val colors = Kind.entries.associateWith { it.colors() }
    val total = remember(entries, selected, zone) { totals(entries, selected, zone) }
    val selectedRows = remember(entries, selected, zone) {
        entries.filter { it.overlaps(startOf(selected, zone), startOf(selected.plusDays(1), zone)) }.sortedBy(Entry::time)
    }
    Screen(snackbar, header = { Header("日常规律", "24 小时作息分布 · 看见每天的节奏", back) }) {
        Panel {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("近 7 天", count == 7, Modifier.weight(1f)) { count = 7 }
                Choice("近 14 天", count == 14, Modifier.weight(1f)) { count = 14 }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ endDate = end.minusDays(count.toLong()).toString(); chooseDay(LocalDate.parse(endDate)) }, shape = controlShape,
                    contentPadding = PaddingValues(8.dp)) { LineIcon(R.drawable.ic_previous, "上一段日期") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    SectionTitle("${days.first().monthValue}.${days.first().dayOfMonth} — ${end.monthValue}.${end.dayOfMonth}",
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Hint(if (days.first().year == end.year) "${end.year} 年" else "${days.first().year} — ${end.year} 年")
                }
                OutlinedButton({ endDate = end.plusDays(count.toLong()).coerceAtMost(today).toString(); chooseDay(LocalDate.parse(endDate)) },
                    enabled = end < today, shape = controlShape, contentPadding = PaddingValues(8.dp)) {
                    LineIcon(R.drawable.ic_next, "下一段日期")
                }
            }
            if (end != today) TextButton({ endDate = today.toString(); chooseDay(today) }) { Text("回到今天") }
            RoutineChart(days, selected, today, timeOf(now, zone).toLocalTime().toSecondOfDay() / 60f,
                marks, chooseDay)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Kind.entries.forEach { kind ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        LineIcon(kind.iconRes, size = 14.dp, tint = colors.getValue(kind).ink)
                        Text(if (kind == Kind.DIAPER) "尿布" else kind.label, fontSize = 12.sp)
                    }
                }
            }
            Hint("点按图表选择日期和时间；拖动左侧时间标尺可逐分钟查看。14 天视图可左右滑动。")
            Hint("睡眠为整段色块，亲喂按已记时长显示；瓶喂、尿布、吸奶为时点短线。红色实线是手动标尺，今天列的绿色虚线表示当前时间。")
            if (store.sleeping > 0) Hint("正在计时的睡眠仅本机可见，醒来保存后才会共享。")
        }
        Panel {
            SectionTitle("${selected.monthValue}月${selected.dayOfMonth}日 · ${if (selected == today) "今天" else "当日记录"}")
            Hint("喂奶 ${total.meals} 次 · 瓶喂 ${total.breast + total.formula} mL · 尿布 ${total.diapers} 次")
            Hint("亲喂 ${secondsText(total.nursing)} · 睡眠 ${sleepSummary(total.sleep)}")
            if (selectedRows.isEmpty()) Hint("这天还没有已保存的记录。")
            selectedRows.forEach { entry ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open(entry.kind, entry) }
                    .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KindBadge(entry.kind)
                    Column(Modifier.weight(1f)) {
                        Text("${clock(entry.time)} · ${entry.kind.label}", style = MaterialTheme.typography.bodyMedium)
                        Hint(entryDetail(entry))
                    }
                    LineIcon(R.drawable.ic_next, "编辑记录", size = 16.dp)
                }
            }
        }
    }
}
