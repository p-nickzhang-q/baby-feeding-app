package com.xiaoya.journal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable internal fun RoutineChart(days: List<LocalDate>, selected: LocalDate, today: LocalDate,
    nowMinute: Float, marks: List<RoutineMark>, chooseDay: (LocalDate) -> Unit) {
    var cursor by rememberSaveable { mutableFloatStateOf(nowMinute) }
    val minute = cursor.roundToInt().coerceIn(0, 1440)
    val time = routineTimeLabel(minute)
    val colors = Kind.entries.associateWith { it.colors() }
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // 列头固定字号，不跟随系统字体放大，避免 7/14 天窄列里被裁切或串位。
    val headerDensity = Density(density.density, fontScale = 1f)
    val chartHeight = 580.dp
    val inset = 10.dp
    val axisWidth = 56.dp
    val contentHeight = with(density) { (chartHeight - inset * 2).toPx() }
    val insetPx = with(density) { inset.toPx() }
    val chooseMinute by rememberUpdatedState<(Float) -> Unit> { y ->
        cursor = routineMinuteAt(y, insetPx, contentHeight).toFloat()
    }
    val chooseDate by rememberUpdatedState(chooseDay)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("标尺 $time", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            color = scheme.error)
        TextButton({ cursor = nowMinute }) { Text("定位现在") }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val visibleWidth = (maxWidth - axisWidth).coerceAtLeast(1.dp)
        val columnsWidth = if (days.size == 7) visibleWidth else visibleWidth.coerceAtLeast((days.size * 44).dp)
        val scroll = rememberScrollState()
        LaunchedEffect(days, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
        Row {
            Spacer(Modifier.width(axisWidth))
            Column(Modifier.width(visibleWidth).horizontalScroll(scroll).width(columnsWidth)) {
                Row(Modifier.fillMaxWidth()) {
                    days.forEach { day ->
                        val chosen = day == selected
                        Surface(Modifier.weight(1f), shape = controlShape,
                            color = if (chosen) scheme.primaryContainer else scheme.surface) {
                            Box(Modifier.height(48.dp).clickable(onClickLabel = "查看 $day 的记录") { chooseDate(day) },
                                contentAlignment = Alignment.Center) {
                                CompositionLocalProvider(LocalDensity provides headerDensity) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center) {
                                        Text("${day.monthValue}月", fontSize = 10.sp,
                                            color = if (chosen) scheme.onPrimaryContainer.copy(alpha = .72f) else scheme.onSurfaceVariant,
                                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                        Text(if (day == today) "今天" else "${day.dayOfMonth}", fontSize = 13.sp,
                                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                            color = if (chosen) scheme.onPrimaryContainer else scheme.onSurface,
                                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                val summary = "${days.first()} 至 ${days.last()} 的作息分布，${marks.size} 个时段或事件。点按选择日期与标尺时间，下方可阅读记录详情。"
                Canvas(Modifier.fillMaxWidth().height(chartHeight).semantics { contentDescription = summary }
                    .pointerInput(days) {
                        detectTapGestures { at ->
                            val index = (at.x / (size.width.toFloat() / days.size)).toInt()
                            days.getOrNull(index)?.let { chooseDate(it); chooseMinute(at.y) }
                        }
                    }) {
                    val top = inset.toPx()
                    val height = size.height - top * 2
                    val width = size.width / days.size
                    fun y(value: Float) = top + height * value / 1440f
                    val selectedIndex = days.indexOf(selected)
                    if (selectedIndex >= 0) drawRect(scheme.primaryContainer.copy(alpha = .35f),
                        Offset(selectedIndex * width, top), Size(width, height))
                    for (hour in 0..24 step 2) drawLine(scheme.outline.copy(alpha = .55f),
                        Offset(0f, y(hour * 60f)), Offset(size.width, y(hour * 60f)), 1.dp.toPx())
                    for (index in 0..days.size) drawLine(scheme.outline.copy(alpha = .35f),
                        Offset(width * index, top), Offset(width * index, top + height), 1.dp.toPx())
                    // Sleep spans the day column; simultaneous events use independent type lanes.
                    marks.sortedBy { if (it.kind == Kind.SLEEP) 0 else 1 }.forEach { mark ->
                        val index = days.indexOf(mark.day)
                        val palette = colors.getValue(mark.kind)
                        val fullWidth = (width - 4.dp.toPx()).coerceAtLeast(1f)
                        val laneWidth = fullWidth / 3
                        val lane = when (mark.kind) { Kind.MEAL -> 0; Kind.DIAPER -> 1; Kind.PUMP -> 2; Kind.SLEEP -> 0 }
                        val xx = index * width + 2.dp.toPx() + if (mark.kind == Kind.SLEEP) 0f else lane * laneWidth
                        val rectWidth = if (mark.kind == Kind.SLEEP) fullWidth else (laneWidth - 1.dp.toPx()).coerceAtLeast(1f)
                        val yy = y(mark.fromMinute)
                        val rectHeight = (y(mark.toMinute) - yy).coerceAtLeast(3.dp.toPx()).coerceAtMost(top + height - yy)
                        val offset = Offset(xx, yy)
                        val rect = Size(rectWidth, rectHeight)
                        drawRect(if (mark.kind == Kind.SLEEP) palette.fill else palette.ink, offset, rect)
                        if (mark.kind == Kind.SLEEP) drawRect(palette.ink.copy(alpha = .65f), offset, rect,
                            style = Stroke(if (mark.ongoing) 2.dp.toPx() else 1.dp.toPx()))
                    }
                    val currentIndex = days.indexOf(today)
                    if (currentIndex >= 0) drawLine(scheme.primary,
                        Offset(currentIndex * width, y(nowMinute)), Offset((currentIndex + 1) * width, y(nowMinute)),
                        2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
                }
            }
        }
        // Keep the axis, crosshair and its touch target outside the horizontally scrolling columns.
        Box(Modifier.padding(top = 48.dp).fillMaxWidth().height(chartHeight)) {
            Canvas(Modifier.fillMaxHeight().width(axisWidth).pointerInput(Unit) {
                detectTapGestures { chooseMinute(it.y) }
            }) {
                for (hour in 0..24 step 2) {
                    val label = measurer.measure("${hour.toString().padStart(2, '0')}:00",
                        TextStyle(color = scheme.onSurfaceVariant, fontSize = 10.sp))
                    val yy = inset.toPx() + contentHeight * hour / 24f
                    drawText(label, topLeft = Offset(0f, yy - label.size.height / 2))
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val yy = inset.toPx() + contentHeight * minute / 1440f
                drawLine(scheme.error, Offset(axisWidth.toPx(), yy), Offset(size.width, yy), 1.5.dp.toPx())
            }
            val drag = rememberDraggableState { delta -> cursor = (cursor + delta / contentHeight * 1440f).coerceIn(0f, 1440f) }
            Box(Modifier.offset {
                val yy = insetPx + contentHeight * minute / 1440f
                IntOffset(0, (yy - 24.dp.toPx()).coerceIn(0f, (chartHeight - 48.dp).toPx()).roundToInt())
            }.width(axisWidth).height(48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = "时间标尺，上下拖动调整"
                    stateDescription = time
                    progressBarRangeInfo = ProgressBarRangeInfo(minute.toFloat(), 0f..1440f, 1439)
                    setProgress { value ->
                        if (!value.isFinite()) false else {
                            cursor = value.roundToInt().coerceIn(0, 1440).toFloat()
                            true
                        }
                    }
                }
                .draggable(drag, Orientation.Vertical), contentAlignment = Alignment.Center) {
                Surface(shape = controlShape, color = scheme.error, contentColor = scheme.onError) {
                    Text(time, Modifier.padding(horizontal = 4.dp, vertical = 6.dp).clearAndSetSemantics { },
                        fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}
