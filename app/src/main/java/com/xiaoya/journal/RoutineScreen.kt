package com.xiaoya.journal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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
                    SectionTitle("${days.first().monthValue}.${days.first().dayOfMonth} — ${end.monthValue}.${end.dayOfMonth}")
                    Hint(if (days.first().year == end.year) "${end.year} 年" else "${days.first().year} — ${end.year} 年")
                }
                OutlinedButton({ endDate = end.plusDays(count.toLong()).coerceAtMost(today).toString(); chooseDay(LocalDate.parse(endDate)) },
                    enabled = end < today, shape = controlShape, contentPadding = PaddingValues(8.dp)) {
                    LineIcon(R.drawable.ic_next, "下一段日期")
                }
            }
            if (end != today) TextButton({ endDate = today.toString(); chooseDay(today) }) { Text("回到今天") }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val chartWidth = if (count == 7) maxWidth else maxWidth.coerceAtLeast((40 + count * 44).dp)
                val scroll = rememberScrollState()
                LaunchedEffect(count, endDate, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Column(Modifier.horizontalScroll(scroll).width(chartWidth)) {
                    Row(Modifier.fillMaxWidth().padding(start = 40.dp)) {
                        days.forEach { day ->
                            val chosen = day == selected
                            Surface(Modifier.weight(1f), shape = controlShape,
                                color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                                Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "查看 $day 的记录") { chooseDay(day) },
                                    contentAlignment = Alignment.Center) {
                                    Text(if (day == today) "今天" else "${day.monthValue}/${day.dayOfMonth}",
                                        fontSize = 12.sp,
                                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                                }
                            }
                        }
                    }
                    val measurer = rememberTextMeasurer()
                    val scheme = MaterialTheme.colorScheme
                    val selectedIndex = days.indexOf(selected)
                    val currentIndex = days.indexOf(today)
                    val nowMinute = timeOf(now, zone).toLocalTime().toSecondOfDay() / 60f
                    val summary = "${days.first()} 至 $end 的作息分布，${marks.size} 个时段或事件。下方可阅读选中日期的记录详情。"
                    Canvas(Modifier.fillMaxWidth().height(580.dp).semantics { contentDescription = summary }
                        .pointerInput(days) {
                            detectTapGestures { at ->
                                val left = 40.dp.toPx()
                                if (at.x >= left) {
                                    val index = ((at.x - left) / ((size.width - left) / days.size)).toInt()
                                    days.getOrNull(index)?.let(chooseDay)
                                }
                            }
                        }) {
                        val left = 40.dp.toPx()
                        val top = 10.dp.toPx()
                        val chartHeight = size.height - 20.dp.toPx()
                        val width = (size.width - left) / days.size
                        fun y(minute: Float) = top + chartHeight * minute / 1440f
                        if (selectedIndex >= 0) drawRect(scheme.primaryContainer.copy(alpha = .35f),
                            Offset(left + selectedIndex * width, top), Size(width, chartHeight))
                        for (hour in 0..24 step 2) {
                            val yy = y(hour * 60f)
                            drawLine(scheme.outline.copy(alpha = .55f), Offset(left, yy), Offset(size.width, yy), 1.dp.toPx())
                            val label = measurer.measure("${hour.toString().padStart(2, '0')}:00",
                                TextStyle(color = scheme.onSurfaceVariant, fontSize = 10.sp))
                            drawText(label, topLeft = Offset(0f, yy - label.size.height / 2))
                        }
                        for (index in 0..days.size) drawLine(scheme.outline.copy(alpha = .35f),
                            Offset(left + width * index, top), Offset(left + width * index, top + chartHeight), 1.dp.toPx())
                        // Sleep spans the day column; simultaneous events use independent type lanes.
                        marks.sortedBy { if (it.kind == Kind.SLEEP) 0 else 1 }.forEach { mark ->
                            val index = days.indexOf(mark.day)
                            val palette = colors.getValue(mark.kind)
                            val fullWidth = (width - 4.dp.toPx()).coerceAtLeast(1f)
                            val laneWidth = fullWidth / 3
                            val lane = when (mark.kind) { Kind.MEAL -> 0; Kind.DIAPER -> 1; Kind.PUMP -> 2; Kind.SLEEP -> 0 }
                            val xx = left + index * width + 2.dp.toPx() + if (mark.kind == Kind.SLEEP) 0f else lane * laneWidth
                            val rectWidth = if (mark.kind == Kind.SLEEP) fullWidth else (laneWidth - 1.dp.toPx()).coerceAtLeast(1f)
                            val yy = y(mark.fromMinute)
                            val height = (y(mark.toMinute) - yy).coerceAtLeast(3.dp.toPx())
                                .coerceAtMost(top + chartHeight - yy)
                            val offset = Offset(xx, yy)
                            val rect = Size(rectWidth, height)
                            drawRect(if (mark.kind == Kind.SLEEP) palette.fill else palette.ink, offset, rect)
                            if (mark.kind == Kind.SLEEP) drawRect(palette.ink.copy(alpha = .65f), offset, rect,
                                style = Stroke(if (mark.ongoing) 2.dp.toPx() else 1.dp.toPx()))
                        }
                        if (currentIndex >= 0) {
                            val yy = y(nowMinute)
                            drawLine(scheme.error, Offset(left + currentIndex * width, yy),
                                Offset(left + (currentIndex + 1) * width, yy), 2.dp.toPx())
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Kind.entries.forEach { kind ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        LineIcon(kind.iconRes, size = 14.dp, tint = colors.getValue(kind).ink)
                        Text(if (kind == Kind.DIAPER) "尿布" else kind.label, fontSize = 12.sp)
                    }
                }
            }
            Hint("点日期或图中某列查看当日明细；14 天视图可左右滑动。")
            Hint("睡眠为整段色块，亲喂按已记时长显示；瓶喂、尿布、吸奶为时点短线。红线表示今天的当前时间。")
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
