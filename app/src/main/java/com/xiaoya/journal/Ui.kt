package com.xiaoya.journal

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val controlShape = RoundedCornerShape(12.dp)
internal val cardShape = RoundedCornerShape(16.dp)
internal val zone: ZoneId get() = ZoneId.systemDefault()
internal fun timeOf(value: Long, zone: ZoneId = com.xiaoya.journal.zone) = Instant.ofEpochMilli(value).atZone(zone)
internal fun clock(value: Long) = timeOf(value).format(DateTimeFormatter.ofPattern("HH:mm"))
internal fun stamp(value: Long) = timeOf(value).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
internal fun fixedClock(minutes: Int) = String.format(Locale.ROOT,"%02d:%02d",minutes/60,minutes%60)
internal fun secondsText(seconds: Long): String = when {
    seconds <= 0 -> "0 分钟"
    seconds < 60 -> "$seconds 秒"
    seconds < 3600 -> "${seconds / 60} 分钟"
    seconds % 3600 < 60 -> "${seconds / 3600} 小时"
    else -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分"
}
internal fun elapsedText(duration: Long) = String.format(Locale.ROOT,"%02d:%02d:%02d",duration/3600,duration/60%60,duration%60)
internal fun relative(time: Long, now: Long) = if (now - time < 60_000) "刚刚" else "${secondsText((now-time)/1000)}前"
internal fun initialTime(day: LocalDate?, now: Long) = if (day == null || day == timeOf(now).toLocalDate()) now
    else day.atTime(timeOf(now).toLocalTime()).atZone(zone).toInstant().toEpochMilli()

@Composable internal fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable internal fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
@Composable internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier.fillMaxWidth(), shape = cardShape, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
@Composable internal fun PrimaryAction(label: String, enabled: Boolean = true, action: () -> Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, shape = controlShape) { Text(label, fontWeight = FontWeight.Bold) }
}
@Composable internal fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.heightIn(min=48.dp), shape = controlShape, contentPadding = PaddingValues(horizontal=4.dp, vertical=4.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        if (selected) {
            LineIcon(R.drawable.ic_check, size = 14.dp)
            Spacer(Modifier.width(4.dp))
        }
        Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
@Composable internal fun NumberInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, suffix: String = "") {
    OutlinedTextField(value, { v -> onChange(v.filter { c -> c in '0'..'9' }.take(4)) }, modifier.fillMaxWidth(), label = { Text(label) },
        suffix = if (suffix.isEmpty()) null else { { Text(suffix) } }, singleLine = true, shape = controlShape,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
@Composable internal fun Notes(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, { onChange(it.take(500)) }, Modifier.fillMaxWidth(), label = { Text("添加备注（选填）") }, shape = controlShape, maxLines = 4)
}
@Composable internal fun Header(title: String, subtitle: String, back: (() -> Unit)? = null, action: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min=60.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(onClick = back) { LineIcon(R.drawable.ic_back, "返回", size = 24.dp) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
            Hint(subtitle)
        }
        action()
    }
}
@Composable internal fun Screen(snackbar: SnackbarHostState, header: @Composable () -> Unit,
                                footer: (@Composable ColumnScope.() -> Unit)? = null,
                                body: @Composable ColumnScope.() -> Unit) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = {
            if (footer != null) Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .navigationBarsPadding().imePadding().padding(horizontal=16.dp, vertical=8.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp), horizontalAlignment=Alignment.CenterHorizontally, content=footer)
            }
        }) { inset ->
        Column(Modifier.padding(inset).consumeWindowInsets(inset)
            .then(if (footer == null) Modifier.navigationBarsPadding() else Modifier).fillMaxSize()) {
            header()
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp).padding(bottom=12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
        }
    }
}
internal fun dayName(day: LocalDate, today: LocalDate) = when (day) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> "${day.monthValue}月${day.dayOfMonth}日"
}

@Composable internal fun TimeRow(label: String, value: Long, max: Long, onPick: (Long) -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val at = timeOf(value, zone)
    val day = at.toLocalDate()
    val today = timeOf(max, zone).toLocalDate()
    val dateLabel = if (day.year == today.year || day == today.minusDays(1)) dayName(day, today)
        else "${day.year}年${day.monthValue}月${day.dayOfMonth}日"
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                TextButton({
                    DatePickerDialog(context, { _, y, m, d -> onPick(recordOnDate(value, LocalDate.of(y, m + 1, d), zone)) },
                        at.year, at.monthValue - 1, at.dayOfMonth).apply { datePicker.maxDate = max }.show()
                }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    Text("$dateLabel · 改日期")
                }
            }
            OutlinedButton({
                TimePickerDialog(context, { _, h, min -> onPick(recordAtTime(value, h, min, zone)) },
                    at.hour, at.minute, true).show()
            }, Modifier.heightIn(min = 48.dp), shape = controlShape, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                Text(clock(value))
                Spacer(Modifier.width(8.dp))
                LineIcon(R.drawable.ic_clock, "改时间", size = 16.dp)
            }
        }
    }
}
internal val LocalSharedRecord = staticCompositionLocalOf { false }

@Composable internal fun RemoveAction(remove: (() -> Unit)?) {
    if (remove == null) return
    var confirm by remember { mutableStateOf(false) }
    TextButton({ confirm=true }, Modifier.heightIn(min=48.dp)) { Text("删除",color=MaterialTheme.colorScheme.error) }
    val shared = LocalSharedRecord.current
    if (confirm) AlertDialog(onDismissRequest={confirm=false}, title={Text("删除这条记录？")}, text={Text(
        if (shared) "会从共享时间线移除，飞书仍保留历史版本。相关间隔提醒会重新计算。"
        else "删除后无法恢复，相关间隔提醒会重新计算。") },
        confirmButton={TextButton({confirm=false; remove()}){Text("确认删除")}}, dismissButton={TextButton({confirm=false}){Text("取消")}})
}
@Composable internal fun Hero(kind: Kind, label: String, value: String, detail: String, strong: Boolean = false, unit: String = "") {
    val colors = MaterialTheme.colorScheme
    val background = when { strong -> colors.primary; kind == Kind.DIAPER -> colors.tertiaryContainer; else -> colors.primaryContainer }
    val foreground = when { strong -> colors.onPrimary; kind == Kind.DIAPER -> colors.onTertiaryContainer; else -> colors.onPrimaryContainer }
    Surface(Modifier.fillMaxWidth().heightIn(min=136.dp), shape=cardShape, color=background, contentColor=foreground) {
        Box {
            Canvas(Modifier.align(Alignment.CenterEnd).width(120.dp).height(132.dp)) {
                val shape=Path().apply {
                    val w=size.width; val h=size.height
                    when(kind) {
                        Kind.MEAL -> { moveTo(.61f*w,.94f*h); quadraticTo(.52f*w,.55f*h,.79f*w,.23f*h); moveTo(.58f*w,.79f*h); quadraticTo(.40f*w,.57f*h,.21f*w,.53f*h); quadraticTo(.31f*w,.83f*h,.58f*w,.79f*h); moveTo(.64f*w,.62f*h); quadraticTo(.63f*w,.31f*h,.92f*w,.32f*h); quadraticTo(.85f*w,.61f*h,.64f*w,.62f*h) }
                        Kind.SLEEP -> { moveTo(.75f*w,.72f*h); cubicTo(.22f*w,.92f*h,.18f*w,.37f*h,.51f*w,.29f*h); cubicTo(.40f*w,.54f*h,.54f*w,.72f*h,.75f*w,.72f*h) }
                        Kind.DIAPER -> { moveTo(.28f*w,.38f*h); quadraticTo(.59f*w,.43f*h,.90f*w,.38f*h); lineTo(.90f*w,.64f*h); cubicTo(.80f*w,.88f*h,.37f*w,.88f*h,.28f*w,.64f*h); close(); moveTo(.28f*w,.56f*h); quadraticTo(.46f*w,.60f*h,.51f*w,.80f*h); moveTo(.90f*w,.56f*h); quadraticTo(.72f*w,.60f*h,.67f*w,.80f*h) }
                        Kind.PUMP -> { moveTo(.63f*w,.25f*h); cubicTo(.55f*w,.42f*h,.37f*w,.50f*h,.37f*w,.66f*h); cubicTo(.37f*w,.90f*h,.88f*w,.90f*h,.88f*w,.66f*h); cubicTo(.88f*w,.50f*h,.71f*w,.42f*h,.63f*w,.25f*h) }
                    }
                }
                drawPath(shape,foreground.copy(alpha=.40f),style=Stroke(1.5.dp.toPx(),cap=StrokeCap.Round))
                listOf(Offset(size.width*.27f,size.height*.26f),Offset(size.width*.86f,size.height*.19f)).forEach { c ->
                    val r=4.dp.toPx(); val col=foreground.copy(alpha=.5f)
                    drawLine(col,c-Offset(r,0f),c+Offset(r,0f),1.dp.toPx()); drawLine(col,c-Offset(0f,r),c+Offset(0f,r),1.dp.toPx())
                }
            }
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label,fontSize=13.sp)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(value,fontSize=42.sp,lineHeight=48.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-1.8).sp, maxLines=1)
                    if (unit.isNotEmpty()) Text(unit,Modifier.padding(bottom=7.dp),fontSize=13.sp)
                }
                Text(detail,fontSize=13.sp)
            }
        }
    }
}
