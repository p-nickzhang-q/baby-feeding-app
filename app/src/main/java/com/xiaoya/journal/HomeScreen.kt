package com.xiaoya.journal

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.ZoneId

@Composable internal fun HomeScreen(store: LocalJournal, day: LocalDate, today: LocalDate, zone: ZoneId, now: Long,
    snackbar: SnackbarHostState, chooseDay: (LocalDate) -> Unit, open: (Kind, Entry?) -> Unit, reminders: () -> Unit) {
    val context = LocalContext.current
    val data = store.entries
    val total = remember(data,day,zone) { totals(data,day,zone) }
    val start = startOf(day,zone)
    val end = startOf(day.plusDays(1),zone)
    val rows = remember(data,start,end) { data.filter { it.overlaps(start,end) }.sortedByDescending(Entry::eventTime) }
    val last = remember(data) { data.latest(Kind.MEAL) }
    var themeMenu by remember { mutableStateOf(false) }
    val quickLabels = listOf("记喂奶", if (store.sleeping != 0L) "睡眠中" else "睡眠", "尿布", "吸奶")
    Screen(snackbar, header={
        Row(Modifier.fillMaxWidth().padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_sprout),null,Modifier.size(36.dp),tint=androidx.compose.ui.graphics.Color.Unspecified)
            Header("宝宝日记","小芽手记",action={
                TextButton(reminders,Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(8.dp)) { Text("提醒") }
                Box {
                    TextButton({ themeMenu=true },Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(8.dp)) { Text("外观") }
                    DropdownMenu(themeMenu,{themeMenu=false}) {
                        listOf("跟随系统","日间","夜间").forEachIndexed { index,label ->
                            DropdownMenuItem(text={Text(if(store.theme==index) "✓ $label" else label)},onClick={store.changeTheme(index);themeMenu=false})
                        }
                    }
                }
            })
        }
    },footer={
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Kind.entries.forEachIndexed { index,kind ->
                val modifier=Modifier.weight(if(index==0) 1.4f else 1f).heightIn(min=52.dp)
                if (index==0) Button({open(kind,null)},modifier,shape=controlShape,contentPadding=PaddingValues(4.dp)) { Text(quickLabels[index],maxLines=1) }
                else TextButton({open(kind,null)},modifier,contentPadding=PaddingValues(4.dp)) { Text(quickLabels[index],maxLines=1) }
            }
        }
    }) {
        val age = last?.let { (now-it.time).coerceAtLeast(0)/60_000 }
        Hero(Kind.MEAL,"距上次喂奶",when { age==null -> "暂无记录"; age<60 -> age.toString(); else -> "${age/60} 小时 ${age%60} 分" },
            last?.let { "${stamp(it.time)} · ${mealTitle(it)}" } ?: "点「记喂奶」添加第一顿",true,if(age!=null && age<60) "分钟" else "")
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            TextButton({
                DatePickerDialog(context,{ _,y,m,d -> chooseDay(LocalDate.of(y,m+1,d)) },day.year,day.monthValue-1,day.dayOfMonth)
                    .apply { datePicker.maxDate=now }.show()
            },Modifier.weight(1f).heightIn(min=48.dp),contentPadding=PaddingValues(0.dp)) {
                Column(Modifier.fillMaxWidth()) {
                    SectionTitle(if (day==today) "今天" else if (day==today.minusDays(1)) "昨天" else "历史记录")
                    Hint("${day.monthValue} 月 ${day.dayOfMonth} 日 · 周${"一二三四五六日"[day.dayOfWeek.value-1]}")
                }
            }
            OutlinedButton({chooseDay(day.minusDays(1))},Modifier.size(48.dp),shape=controlShape,contentPadding=PaddingValues(0.dp)) {Text("‹",fontSize=24.sp)}
            Spacer(Modifier.width(4.dp))
            OutlinedButton({chooseDay(day.plusDays(1))},Modifier.size(48.dp),enabled=day<today,shape=controlShape,contentPadding=PaddingValues(0.dp)) {Text("›",fontSize=24.sp)}
        }
        Panel {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Stat("喂奶","${total.meals} 次"); Stat("亲喂","${total.nursing / 60} 分")
                Stat("瓶喂","${total.breast+total.formula} mL"); Stat("尿布","${total.diapers} 次")
                Stat("睡眠","${total.sleep / 60} 分")
            }
            if(total.breast+total.formula>0) Hint("瓶喂：母乳 ${total.breast} mL · 奶粉 ${total.formula} mL")
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) { SectionTitle("记录时间线"); Hint("${rows.size} 条") }
        if (rows.isEmpty()) Panel { Hint("这天还没有记录。") }
        rows.forEach { entry ->
            Row(Modifier.fillMaxWidth().heightIn(min=60.dp).clickable { open(entry.kind,entry) }.padding(vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                val warm = entry.kind == Kind.DIAPER
                Surface(shape=controlShape, color=if(warm) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer) {
                    Box(Modifier.size(40.dp),contentAlignment=Alignment.Center) { Text(when(entry.kind){Kind.MEAL->"奶";Kind.SLEEP->"眠";Kind.DIAPER->"换";Kind.PUMP->"吸"}) }
                }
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
@Composable private fun Stat(label: String,value: String) {
    Column(horizontalAlignment=Alignment.CenterHorizontally) { Text(value,fontSize=14.sp,fontWeight=FontWeight.Bold); Hint(label) }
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
