package com.xiaoya.journal

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private lateinit var store: LocalJournal
    private var requested by mutableStateOf<Kind?>(null)
    private var resumed by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalJournal(this)
        if (savedInstanceState == null) requested = target(intent)
        setContent { App() }
    }
    override fun onResume() {
        super.onResume()
        resumed++
        Reminders.sync(this, store)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requested = target(intent)
    }
    private fun target(intent: Intent) = if (intent.action == Reminders.OPEN)
        Kind.entries.firstOrNull { it.name == intent.getStringExtra(Reminders.KIND) } else null

    @Composable private fun App() {
        val dark = when (store.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
        SideEffect {
            val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
            enableEdgeToEdge(style, style)
        }
        val refresh = resumed
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(refresh) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
        var page by rememberSaveable { mutableStateOf("home") }
        var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
        var entryId by rememberSaveable { mutableStateOf<String?>(null) }
        var reminderKind by rememberSaveable { mutableStateOf(Kind.MEAL.name) }
        var fromPump by rememberSaveable { mutableStateOf(false) }
        val drafts = rememberSaveableStateHolder()
        var formVersion by rememberSaveable { mutableIntStateOf(0) }
        val formKey = "record_$formVersion"
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val sharingStatus = remember { SharingUiState() }
        RunJournalSharing(store, sharingStatus, page !in setOf("home", "sharing")) {
            Reminders.sync(this, store)
        }
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val day = selectedDay?.let(LocalDate::parse)?.coerceAtMost(today) ?: today
        fun show(message: String) { scope.launch { snackbar.showSnackbar(message) } }
        fun home() { drafts.removeState(formKey); page = "home"; entryId = null; fromPump = false }
        fun open(kind: Kind, row: Entry? = null) {
            if (row != null && store.isSharedRecord(row.id) && store.sharing?.conflicts?.containsKey(row.id) == true) { page = "sharing"; return }
            drafts.removeState(formKey); formVersion++; entryId = row?.id; page = kind.name; fromPump = false
        }
        fun back() {
            when (page) {
                "reminders" -> {
                    page = if (fromPump) Kind.PUMP.name else "home"
                    fromPump = false
                }
                "updates", "sharing", "growth" -> page = "settings"
                "routine" -> page = "home"
                "voice" -> home()
                "feishu" -> page = "sharing"
                else -> home()
            }
        }
        fun saveVoice(entries: List<Entry>, finishesSleep: Boolean) {
            if (entries.isEmpty()) return
            val saved = mutableListOf<Entry>()
            for (entry in entries) {
                val done = runCatching { store.put(entry, finishesSleep && entry.kind == Kind.SLEEP) }.getOrDefault(false)
                if (!done) {
                    saved.forEach { item -> runCatching { store.delete(item) } }
                    Reminders.sync(this, store)
                    show("保存失败，请重试")
                    return
                }
                saved.add(entry)
            }
            Reminders.sync(this, store)
            selectedDay = Instant.ofEpochMilli(entries.first().eventTime).atZone(zone).toLocalDate()
                .takeUnless { it == today }?.toString()
            home(); show("已保存 ${entries.size} 条记录")
        }
        fun save(entry: Entry, finishSleep: Boolean) {
            if (!runCatching { store.put(entry, finishSleep) }.getOrDefault(false)) { show("保存失败，请重试"); return }
            Reminders.sync(this, store)
            selectedDay = Instant.ofEpochMilli(entry.eventTime).atZone(zone).toLocalDate().takeUnless { it == today }?.toString()
            home(); show("已保存${entry.kind.label}记录")
        }
        LaunchedEffect(requested) {
            requested?.let { kind ->
                selectedDay = null
                open(kind)
                requested = null
            }
        }
        BackHandler(page != "home") { back() }
        JournalTheme(dark) {
            val row = store.entries.find { it.id == entryId }
            val delete: (() -> Unit)? = row?.let { item ->
                {
                    if (runCatching { store.delete(item) }.getOrDefault(false)) { Reminders.sync(this, store); home(); show("已删除记录") }
                    else show("删除失败，请重试")
                }
            }
            val sharedRecord = row != null && store.isSharedRecord(row.id)
            CompositionLocalProvider(LocalSharedRecord provides sharedRecord) {
                key(page, entryId) {
                    when (page) {
                        "home" -> HomeScreen(store, day, today, zone, now, snackbar,
                            { selectedDay = it.takeUnless { d -> d == today }?.toString() }, ::open,
                            reminders = { fromPump = false; page = "reminders" }, settings = { page = "settings" },
                            routine = { page = "routine" }, voice = { page = "voice" },
                            sharing = store.sharing?.let { { page = "sharing" } },
                            sharingLabel = store.sharing?.let { shared -> when {
                                shared.conflicts.isNotEmpty() -> "${shared.conflicts.size} 条共享冲突"
                                store.sharingPaused -> "共享已暂停"
                                shared.pending.isNotEmpty() -> "${shared.pending.size} 项待同步"
                                else -> sharingTitle
                            } })
                        "voice" -> VoiceScreen(store, ::back, snackbar, ::saveVoice)
                        "routine" -> RoutineScreen(store, day, today, now, zone,
                            { selectedDay = it.takeUnless { d -> d == today }?.toString() },
                            { kind, entry -> open(kind, entry) }, ::back, snackbar)
                        "settings" -> SettingsScreen(store.theme, store::changeTheme, { page = "updates" },
                            { page = "sharing" }, { page = "growth" }, ::back, snackbar)
                        "growth" -> GrowthScreen(store, now, ::back, snackbar, ::show)
                        "sharing" -> JournalSharingScreen(store, sharingStatus, ::back,
                            { page = "feishu" }, { Reminders.sync(this, store) }, snackbar)
                        "feishu" -> FeishuConnectionScreen(::back, snackbar, store) {
                            sharingStatus.message = null
                            Reminders.sync(this, store)
                        }
                        "updates" -> UpdateScreen(::back, snackbar)
                        "reminders" -> ReminderScreen(store, Kind.valueOf(reminderKind), { reminderKind = it.name }, now, zone,
                            refresh, ::back, snackbar, { kind, rule ->
                                if (store.putRule(kind, rule)) { Reminders.sync(this, store); show("已保存提醒设置") }
                                else show("保存失败，请重试")
                            })
                        Kind.MEAL.name -> MealScreen(row, now, ::back, delete, snackbar, { save(it, false) })
                        Kind.SLEEP.name -> SleepScreen(store, row, if (row == null) day else null, now, ::back, delete, snackbar, ::save, ::show)
                        Kind.DIAPER.name -> DiaperScreen(store, row, if (row == null) day else null, now, ::back, delete, snackbar, { save(it, false) })
                        Kind.PUMP.name -> drafts.SaveableStateProvider(formKey) {
                            PumpScreen(store, row, if (row == null) day else null, now, ::back, delete, snackbar, { save(it, false) }, {
                                reminderKind = Kind.PUMP.name; fromPump = true; page = "reminders"
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun JournalTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFD0E3D0), onPrimary = Color(0xFF11231C), primaryContainer = Color(0xFF23493A),
        onPrimaryContainer = Color(0xFFF4F8EF), background = Color(0xFF11231C), surface = Color(0xFF1B342A),
        onBackground = Color(0xFFF4F8EF), onSurface = Color(0xFFF4F8EF), onSurfaceVariant = Color(0xFFB8CCBE),
        outline = Color(0xFF4F6358), tertiaryContainer = Color(0xFF734329), onTertiaryContainer = Color(0xFFF4E4D7),
    ) else lightColorScheme(
        primary = Color(0xFF23493A), onPrimary = Color.White, primaryContainer = Color(0xFFE1EBDF),
        onPrimaryContainer = Color(0xFF182E26), background = Color(0xFFFCFAF4), surface = Color.White,
        onBackground = Color(0xFF182E26), onSurface = Color(0xFF182E26), onSurfaceVariant = Color(0xFF4F6358),
        outline = Color(0xFFDDE1D7), tertiaryContainer = Color(0xFFF4E4D7), onTertiaryContainer = Color(0xFF734329),
    )
    MaterialTheme(colorScheme = colors, content = content)
}
