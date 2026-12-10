package com.xiaoya.journal

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/**
 * Measurements live here, not on the care timeline: a weight is not an event that
 * happened at a time of day, and it must not disturb daily totals or reminders.
 */
@Composable internal fun GrowthScreen(
    store: LocalJournal,
    now: Long,
    back: () -> Unit,
    snackbar: SnackbarHostState,
    show: (String) -> Unit,
) {
    var draft by remember { mutableStateOf<Growth?>(null) }
    val today = growthToday(now)
    val all = store.growth
    val ordered = all.newestFirst()
    Screen(snackbar, header = { Header("成长记录", "体重和身高不进入时间线", back) }, footer = {
        PrimaryAction("添加测量", draft == null) { draft = Growth(newGrowthId(), growthDayOf(today)) }
        Hint(if (store.sharing != null) "共享已开启：保存后会写入飞书成长表"
             else "只保存在本机，开启共享后才会上传")
    }) {
        if (ordered.isEmpty()) {
            Panel {
                SectionTitle("还没有测量记录")
                Hint("定期量一次体重或身高，记下日期就够了。这里不会生成照护事件，也不影响提醒。")
            }
        }
        ordered.forEach { item ->
            val previous = previousOf(item, all)
            val weight = item.weightG
            val height = item.heightMm
            Panel(Modifier.clickable { draft = item }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionTitle(dayLabel(item, today))
                        if (item.note.isNotBlank()) Hint(item.note)
                    }
                    LineIcon(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    weight?.let {
                        Column {
                            Text(growthWeightText(it), fontWeight = FontWeight.Bold, fontSize = MaterialTheme.typography.titleLarge.fontSize)
                            val delta = weightDelta(item, previous)
                            Hint(if (delta == null || delta == 0) "体重" else "体重 · ${deltaText(delta, "g")}")
                        }
                    }
                    height?.let {
                        Column {
                            Text(growthHeightText(it), fontWeight = FontWeight.Bold, fontSize = MaterialTheme.typography.titleLarge.fontSize)
                            val delta = heightDelta(item, previous)
                            Hint(if (delta == null || delta == 0) "身高" else "身高 · ${deltaText(delta, "mm")}")
                        }
                    }
                }
            }
        }
        if (ordered.isNotEmpty()) Hint("变化对比的是同一项目上一次测量；两项不是同一天量时，各自找最近的一次。")
    }
    draft?.let { current ->
        GrowthEditor(current, today,
            onDismiss = { draft = null },
            onDelete = if (store.growth.any { it.id == current.id }) { {
                draft = null
                if (store.deleteGrowth(current)) show("已删除这条测量")
                else show("删除失败，请重试")
            } } else null,
            shared = store.sharing != null,
            onSave = { saved ->
                draft = null
                if (store.putGrowth(saved)) show("已保存${dayLabel(saved, today)}的测量")
                else show("保存失败，请重试")
            })
    }
}

private fun dayLabel(item: Growth, today: LocalDate): String {
    val day = item.date
    val base = when (day) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${day.monthValue}月${day.dayOfMonth}日"
    }
    return if (day.year == today.year) base else "${day.year}年$base"
}

@Composable private fun GrowthEditor(
    original: Growth,
    today: LocalDate,
    shared: Boolean,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (Growth) -> Unit,
) {
    val context = LocalContext.current
    var day by remember(original.id) { mutableStateOf(original.date) }
    var weight by remember(original.id) { mutableStateOf(original.weightG?.let { growthWeightText(it).removeSuffix(" kg") }.orEmpty()) }
    var height by remember(original.id) { mutableStateOf(original.heightMm?.let { growthHeightText(it).removeSuffix(" cm") }.orEmpty()) }
    var note by remember(original.id) { mutableStateOf(original.note) }
    var confirmDelete by remember { mutableStateOf(false) }

    val grams = if (weight.isBlank()) null else parseWeightGrams(weight)
    val mm = if (height.isBlank()) null else parseHeightMm(height)
    val weightBad = weight.isNotBlank() && grams == null
    val heightBad = height.isNotBlank() && mm == null
    val valid = !weightBad && !heightBad && (grams != null || mm != null) && day <= today

    val message = when {
        weightBad -> "体重请填 0.2–60 kg，最多两位小数"
        heightBad -> "身高请填 20–150 cm，最多一位小数"
        grams == null && mm == null -> "体重和身高至少填一项"
        day > today -> "日期不能晚于今天"
        else -> "只记日期，不记时刻"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original.weightG == null && original.heightMm == null) "添加测量" else "修改测量") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({
                    DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d) },
                        day.year, day.monthValue - 1, day.dayOfMonth).apply {
                        // Android's picker compares milliseconds in the device zone, so the cap is the end of today.
                        datePicker.maxDate = today.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault())
                            .toInstant().toEpochMilli() - 1
                    }.show()
                }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    Text("${day.monthValue}月${day.dayOfMonth}日 · 改日期")
                }
                OutlinedTextField(weight, { v -> weight = filterDecimal(v) }, Modifier.fillMaxWidth(),
                    label = { Text("体重") }, suffix = { Text("kg") }, singleLine = true, shape = controlShape,
                    isError = weightBad, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(height, { v -> height = filterDecimal(v) }, Modifier.fillMaxWidth(),
                    label = { Text("身高") }, suffix = { Text("cm") }, singleLine = true, shape = controlShape,
                    isError = heightBad, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth(),
                    label = { Text("备注（选填）") }, shape = controlShape, maxLines = 3)
                Hint(message)
                if (onDelete != null) TextButton({ confirmDelete = true }, Modifier.heightIn(min = 48.dp)) {
                    Text("删除这条测量", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(original.copy(day = growthDayOf(day), weightG = grams, heightMm = mm, note = note.trim()))
            }, enabled = valid) { Text("保存") }
        },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
    if (confirmDelete && onDelete != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("删除这条测量？") },
        text = { Text(if (shared) "会从共享记录里移除，飞书仍保留历史版本。" else "删除后无法恢复。") },
        confirmButton = { TextButton({ confirmDelete = false; onDelete() }) { Text("确认删除") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("取消") } },
    )
}

private fun filterDecimal(text: String): String {
    val clean = text.filter { it in '0'..'9' || it == '.' }
    val dot = clean.indexOf('.')
    if (dot < 0) return clean.take(4)
    return (clean.substring(0, dot + 1) + clean.substring(dot + 1).filter { it in '0'..'9' }.take(2)).take(7)
}
