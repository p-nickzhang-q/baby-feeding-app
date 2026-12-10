package com.xiaoya.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable internal fun SettingsScreen(
    theme: Int,
    changeTheme: (Int) -> Unit,
    updates: () -> Unit,
    feishu: () -> Unit,
    growth: () -> Unit,
    back: () -> Unit,
    snackbar: SnackbarHostState,
) {
    Screen(snackbar, header = { Header("设置", if (BuildConfig.FEISHU_TRIAL) "外观与飞书连接" else "外观、共享与版本", back) }) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_appearance)
                Column {
                    SectionTitle("外观")
                    Hint("选择 App 的显示模式")
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("跟随系统", "日间", "夜间").forEachIndexed { index, label ->
                    val selected = theme == index
                    Surface(
                        modifier = Modifier.weight(1f), shape = controlShape,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Row(Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) { changeTheme(index) }
                            .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            if (selected) {
                                LineIcon(R.drawable.ic_check, size = 14.dp)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        OutlinedCard(onClick = growth, modifier = Modifier.fillMaxWidth(), shape = cardShape,
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_sprout)
                Column(Modifier.weight(1f)) {
                    SectionTitle("成长记录")
                    Hint("体重、身高 · 不进入时间线")
                }
                LineIcon(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedCard(onClick = feishu, modifier = Modifier.fillMaxWidth(), shape = cardShape,
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_info)
                Column(Modifier.weight(1f)) {
                    SectionTitle(sharingTitle)
                    Hint(if (BuildConfig.FEISHU_TRIAL) "连接飞书 · 仅使用虚构记录" else "可选 · 和家人共用飞书表格")
                }
                LineIcon(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!BuildConfig.FEISHU_TRIAL) OutlinedCard(onClick = updates, modifier = Modifier.fillMaxWidth(), shape = cardShape,
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_version)
                Column(Modifier.weight(1f)) {
                    SectionTitle("版本更新")
                    Hint("当前版本 v${BuildConfig.VERSION_NAME}")
                }
                LineIcon(R.drawable.ic_next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LineIcon(R.drawable.ic_info, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Hint("未开启共享时，记录仅保存在此设备")
        }
    }
}
