package com.xiaoya.journal

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.UUID

private val timerSaver = listSaver<NursingTimer, Long>(
    save = { listOf(it.leftMs, it.rightMs, it.side.toLong(), it.since) },
    restore = { NursingTimer(it[0], it[1], it[2].toInt(), it[3]) },
)

@Composable internal fun MealScreen(row: Entry?, day: LocalDate?, now: Long, back: () -> Unit,
    remove: (() -> Unit)?, snackbar: SnackbarHostState, save: (Entry) -> Unit) {
    var time by rememberSaveable { mutableLongStateOf(row?.time ?: initialTime(day, now)) }
    var note by rememberSaveable { mutableStateOf(row?.note.orEmpty()) }
    var nurse by rememberSaveable { mutableStateOf((row?.nursing ?: 0) > 0) }
    var bottle by rememberSaveable { mutableStateOf((row?.breast ?: 0) > 0) }
    var formula by rememberSaveable { mutableStateOf((row?.formula ?: 0) > 0) }
    var automatic by rememberSaveable { mutableStateOf(false) }
    var split by rememberSaveable { mutableStateOf((row?.left ?: 0) + (row?.right ?: 0) > 0) }
    var totalText by rememberSaveable { mutableStateOf(row?.nursing?.takeIf { it>0 }?.let { ((it+59)/60).toString() }.orEmpty()) }
    var leftText by rememberSaveable { mutableStateOf(row?.left?.takeIf { it>0 }?.let { ((it+59)/60).toString() }.orEmpty()) }
    var rightText by rememberSaveable { mutableStateOf(row?.right?.takeIf { it>0 }?.let { ((it+59)/60).toString() }.orEmpty()) }
    var breastText by rememberSaveable { mutableStateOf(row?.breast?.takeIf { it>0 }?.toString().orEmpty()) }
    var formulaText by rememberSaveable { mutableStateOf(row?.formula?.takeIf { it>0 }?.toString().orEmpty()) }
    var timer by rememberSaveable(stateSaver = timerSaver) { mutableStateOf(NursingTimer()) }
    val tick = remember(now) { SystemClock.elapsedRealtime() }
    fun minutes(text: String, original: Long?): Long {
        val parsed=text.toLongOrNull() ?: return 0
        return if (original != null && parsed == (original+59)/60) original else parsed*60
    }
    val left = if (!nurse) 0 else if (automatic) timer.seconds(1,tick) else if (split) minutes(leftText,row?.left) else 0
    val right = if (!nurse) 0 else if (automatic) timer.seconds(2,tick) else if (split) minutes(rightText,row?.right) else 0
    val duration = if (!nurse) 0 else if (automatic || split) left+right else minutes(totalText,row?.nursing)
    val breast = if (bottle) breastText.toIntOrNull() ?: 0 else 0
    val powder = if (formula) formulaText.toIntOrNull() ?: 0 else 0
    val valid = (nurse || bottle || formula) && (!nurse || duration in 1..86400) &&
        (!bottle || breast in 1..2000) && (!formula || powder in 1..2000) && time<=now
    fun pause() { if (timer.side != 0) timer = timer.toggle(timer.side,SystemClock.elapsedRealtime()) }
    Screen(snackbar, header={ Header(if (row==null) "记喂奶" else "编辑喂奶", "把这一顿一起记下来",back,{ RemoveAction(remove) }) },footer={
        PrimaryAction("保存本次喂奶",valid) {
            val latest = SystemClock.elapsedRealtime()
            val l = if(nurse && automatic) timer.seconds(1,latest) else left
            val r = if(nurse && automatic) timer.seconds(2,latest) else right
            save(Entry(row?.id ?: UUID.randomUUID().toString(),Kind.MEAL,time,nursing=if(nurse && automatic) l+r else duration,
                left=l,right=r,breast=breast,formula=powder,note=note.trim()))
        }
        Hint(when {
            time>now -> "喂奶时间不能晚于现在"
            !valid -> "请选择喂养方式，填写时长或奶量"
            else -> listOfNotNull("1 次喂奶",duration.takeIf { it>0 }?.let { "${secondsText(it)}亲喂" },
                (breast+powder).takeIf { it>0 }?.let { "$it mL 瓶喂" }).joinToString(" · ")
        })
    }) {
        TimeRow("喂奶时间",time,now) { time=it }
        SectionTitle("喂养方式 · 可多选")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Choice("亲喂",nurse,Modifier.weight(1f)) { nurse=!nurse; if(!nurse) pause() }
            Choice("母乳瓶喂",bottle,Modifier.weight(1f)) { bottle=!bottle }
            Choice("奶粉",formula,Modifier.weight(1f)) { formula=!formula }
        }
        if(nurse) Panel {
            SectionTitle("亲喂时长")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Choice("手动补记",!automatic,Modifier.weight(1f)) {
                    if (automatic && (left+right)>0) {
                        split=true; leftText=((left+59)/60).toString(); rightText=((right+59)/60).toString()
                    }
                    pause(); automatic=false
                }
                Choice("左右计时",automatic,Modifier.weight(1f)) { automatic=true }
            }
            if (automatic) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    (1..2).forEach { side ->
                        Choice("${if(side==1) "左" else "右"} ${elapsedText(timer.seconds(side,tick))}",timer.side==side,Modifier.weight(1f)) {
                            if (row==null && timer.leftMs+timer.rightMs==0L && timer.side==0 && timeOf(time).toLocalDate()==timeOf(now).toLocalDate()) time=System.currentTimeMillis()
                            timer=timer.toggle(side,SystemClock.elapsedRealtime())
                        }
                    }
                }
                Hint(if (timer.side==0) "点任一侧开始计时" else "点当前侧暂停；切换侧会停止上一侧")
            } else if (split) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    NumberInput("左侧",leftText,{leftText=it},Modifier.weight(1f),"分")
                    NumberInput("右侧",rightText,{rightText=it},Modifier.weight(1f),"分")
                }
                Choice("改填总时长",false) { totalText=((duration+59)/60).toString(); split=false }
            } else {
                NumberInput("总时长",totalText,{totalText=it},suffix="分")
                Choice("按左右侧填",false) { split=true }
            }
        }
        if(bottle || formula) Panel {
            SectionTitle("实际喝下的量")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(bottle) NumberInput("母乳瓶喂",breastText,{breastText=it},Modifier.weight(1f),"mL")
                if(formula) NumberInput("奶粉",formulaText,{formulaText=it},Modifier.weight(1f),"mL")
            }
        }
        Notes(note) { note=it }
    }
}
