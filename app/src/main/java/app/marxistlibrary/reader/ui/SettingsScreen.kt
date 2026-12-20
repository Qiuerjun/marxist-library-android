package app.marxistlibrary.reader.ui

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import app.marxistlibrary.reader.settings.Accent
import app.marxistlibrary.reader.settings.DisplayMode
import app.marxistlibrary.reader.settings.Motion
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.R
import app.marxistlibrary.reader.catalog.ArchiveStorage
import app.marxistlibrary.reader.library.LibraryBackup
import app.marxistlibrary.reader.settings.Appearance
import app.marxistlibrary.reader.settings.CoverStyle
import app.marxistlibrary.reader.settings.ReadingSettings
import app.marxistlibrary.reader.settings.ReadingWidth
import app.marxistlibrary.reader.settings.ReaderFont
import app.marxistlibrary.reader.sources.ConnectionIssue
import app.marxistlibrary.reader.sources.MainSource
import app.marxistlibrary.reader.sources.ProbeResult
import app.marxistlibrary.reader.sources.ProbeStatus
import app.marxistlibrary.reader.sources.Source
import app.marxistlibrary.reader.sources.probeStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    model: LibraryModel, page: String, section: (String) -> Unit, back: () -> Unit, open: (DocumentRoute) -> Unit
) {
    val context = LocalContext.current
    val originalPageDataCleared = stringResource(R.string.original_page_data_cleared)
    val prefs by model.preferences.collectAsStateWithLifecycle()
    val mirrors = page == "内容来源"
    val sources = if (mirrors) model.mirrors.sources.collectAsStateWithLifecycle(initialValue = emptyList()).value else emptyList()
    val checks = if (mirrors) model.mirrors.checks.collectAsStateWithLifecycle().value else emptyMap()
    val network = if (mirrors) model.mirrors.networkIds.collectAsStateWithLifecycle(initialValue = 0L).value else 0L
    val checking = if (mirrors) model.mirrors.checking.collectAsStateWithLifecycle(initialValue = emptySet()).value else emptySet()
    var scanning by remember { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var opening by rememberSaveable { mutableStateOf(false) }
    var aboutDocument by rememberSaveable { mutableStateOf<AboutDocument?>(null) }
    var showAppUpdate by rememberSaveable { mutableStateOf(false) }
    var storage by remember { mutableStateOf<ArchiveStorage?>(null) }
    var backup by remember { mutableStateOf<LibraryBackup?>(null) }
    var backupWork by remember { mutableStateOf<String?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var clearWebDialog by rememberSaveable { mutableStateOf(false) }
    var clearingWeb by remember { mutableStateOf(false) }

    LaunchedEffect(model, page) {
        if (page == "网络与存储") storage = model.archive.storageUsage()
    }
    val backupFile = remember(context.cacheDir) { File(context.cacheDir, "library-backup-export.json") }
    val backupScope = rememberCoroutineScope()

    fun write(uri: Uri, contents: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(contents.toByteArray(Charsets.UTF_8)) }
            ?: throw java.io.IOException("无法写入所选文件")
    }

    fun workOnBackup(label: String, action: suspend () -> Unit) {
        if (backupWork != null) return
        backupWork = label
        backupScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                model.notice(failure.message?.take(140) ?: "书架备份操作未完成")
            } finally {
                backupWork = null
            }
        }
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        workOnBackup("正在导出书架备份") {
            withContext(Dispatchers.IO) {
                try {
                    if (uri != null) {
                        if (!backupFile.isFile) throw IOException("备份临时文件已清理，请重新导出")
                        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                            backupFile.inputStream().use { it.copyTo(output) }
                        } ?: throw IOException("无法写入所选文件")
                    }
                } finally {
                    backupFile.delete()
                }
            }
            if (uri != null) model.notice("已导出备份")
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) workOnBackup("正在检查备份文件") {
            backup = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { model.library.extract(it) }
                    ?: throw IOException("无法读取所选文件")
            }
        }
    }
    val exportNotes = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) workOnBackup("正在导出阅读笔记") {
            val notes = model.library.exportNotes()
            withContext(Dispatchers.IO) { write(uri, notes) }
            model.notice("已导出阅读笔记")
        }
    }

    val history by model.settings.searchHistory.collectAsStateWithLifecycle(initialValue = false to emptyList())
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .swipeBack(backupWork == null && !cleaning && !clearingWeb)) {
        Toolbar(page.ifEmpty { "设置" }, back)
        LazyColumn(Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 680.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 30.dp, top = 12.dp)) {
            if (page.isEmpty()) item("menu") {
                SettingsHeading("显示与阅读")
                SettingsGroup {
                    EntryRow("应用外观", listOf(prefs.display.label,
                        if (prefs.dynamic && Build.VERSION.SDK_INT >= 31) "壁纸取色" else prefs.accent.label,
                        "动效${prefs.motion.label}").joinToString("，"), Glyph.THEME) { section("应用外观") }
                    EntryRow("阅读排版", "${prefs.appearance.label}，${prefs.font.label} ${prefs.fontSize} sp", Glyph.TYPE) {
                        section("阅读排版")
                    }
                    SettingSwitch(history.first, "本机搜索历史", "保留最近 10 条搜索，关闭后清空", icon = Glyph.CLOCK) { value -> model.action { model.settings.keepSearches(value) } }
                }
                SettingsHeading("文库与数据")
                SettingsGroup {
                    EntryRow("内容来源", if (prefs.fixedSource.isEmpty()) "自动选源" else "固定镜像", Glyph.LINK) { section("内容来源") }
                    EntryRow("网络与存储", "下载限制、文库检查与缓存", Glyph.DOWNLOAD) { section("网络与存储") }
                    EntryRow("备份与导出", "书架、阅读记录与笔记", Glyph.NOTES) { section("备份与导出") }
                }
                Spacer(Modifier.height(16.dp))
                SettingsGroup {
                    EntryRow(stringResource(R.string.about_title), "检查应用更新、许可与声明", Glyph.BOOK) { section("关于") }
                }
            }
            if (page == "应用外观") item("theme") {
                AppAppearance(model, prefs)
            }
            if (page == "阅读排版") item("reader") {
                SettingsHeading("阅读纸张")
                AppearanceOptions(model, prefs)
                SettingsHeading("正文与翻页")
                SettingsGroup { TypographyOptions(model, prefs) }
            }
            if (page == "内容来源") {
                item("mirror") {
                    SectionTitle("镜像选择", if (scanning) "检测中" else "检测全部") {
                        if (!scanning) {
                            scanning = true
                            model.action {
                                try { model.mirrors.inspectAll() } finally { scanning = false }
                            }
                        }
                    }
                    PreferenceRow("自动选源", "优先主站，超时或缺页时尝试其他来源") {
                        RadioButton(prefs.fixedSource.isEmpty(), { model.action { model.settings.fixedSource("") } })
                    }
                    Text("响应时间取中文首页。达到 2.5 秒时标为较慢，样本文献另行检测。",
                        Modifier.padding(top = 10.dp, bottom = 3.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                items(sources, key = { it.id }) { source ->
                    val observed = checks[source.id]?.takeIf { it.network == network }
                    val stale = observed?.takeIf { it.problem == null }?.latestYear?.let { year ->
                        checks[MainSource.id]?.takeIf { it.network == network && it.problem == null }?.latestYear?.let { year < it }
                    } == true
                    val status = probeStatus(observed, (source.id to network) in checking, network != 0L)
                    MirrorOption(source, observed, status, stale, prefs.fixedSource == source.id,
                        choose = { model.action { model.settings.fixedSource(source.id) } },
                        probe = { model.action { model.mirrors.probe(source) } },
                        remove = { model.action { model.mirrors.remove(source.id) } },
                        allowLocalNetwork = { allowed -> model.action { model.mirrors.allowLocalNetwork(source.id, allowed) } }
                    )
                }
                item("extra-sources") {
                    TextButton(onClick = { adding = true }) { Text("添加自定义 HTTPS 镜像") }
                    TextButton(onClick = { opening = true }) { Text("粘贴文库链接") }
                }
            }
            if (page == "网络与存储") item("network") {
                SettingsGroup {
                    SettingSwitch(prefs.wifiOnly, "仅 Wi-Fi 下载", "限制后台下载使用的网络") { value -> model.action { model.downloads.setWifiOnly(value) } }
                    SettingSwitch(prefs.useSystemProxy, "使用系统代理", "通过系统代理访问公开镜像，域名可由代理解析") { value -> model.action { model.settings.useSystemProxy(value) } }
                    SettingSwitch(prefs.autoRefresh, "定时检查文库更新", "联网时每天尝试刷新站方 RSS") { value -> model.action { model.app.setPeriodicRefresh(value) } }
                    val usage = storage
                    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
                    val details = usage?.let {
                        "临时缓存 ${size(it.cache)}\n离线文献 ${size(it.offline)}\n待续传文件 ${size(it.partial)}"
                    }.orEmpty()
                    PreferenceRow("文献存储", details) {
                        TextButton(enabled = usage != null && !cleaning, onClick = {
                            cleaning = true
                            model.action {
                                try {
                                    val freed = model.archive.trimCache(clear = true)
                                    model.covers.evictAll()
                                    storage = model.archive.storageUsage()
                                    model.notice("已清理 ${android.text.format.Formatter.formatShortFileSize(context, freed)} 缓存")
                                } finally { cleaning = false }
                            }
                        }) { Text("清理缓存") }
                    }
                    if (cleaning) LoadingPanel("正在清理缓存")
                    else if (usage == null) LoadingPanel("正在统计存储占用")
                    EntryRow(
                        stringResource(R.string.original_page_clear_data),
                        stringResource(R.string.original_page_clear_data_details),
                        Glyph.REFRESH
                    ) { if (!clearingWeb) clearWebDialog = true }
                }
            }
            if (page == "备份与导出") item("backup") {
                SettingsGroup {
                    backupWork?.let { LoadingPanel(it) }
                    EntryRow("导出书架备份", "收藏、书签、笔记和阅读进度", Glyph.DOWNLOAD) {
                        workOnBackup("正在准备书架备份") {
                            var pickerOpened = false
                            try {
                                withContext(Dispatchers.IO) {
                                    backupFile.outputStream().buffered().use { model.library.export(it) }
                                }
                                exportBackup.launch("文库书架备份.json")
                                pickerOpened = true
                            } finally {
                                if (!pickerOpened) withContext(NonCancellable + Dispatchers.IO) { backupFile.delete() }
                            }
                        }
                    }
                    EntryRow("恢复书架备份", "选择备份文件后预览可导入的项目", Glyph.SHELF) {
                        if (backupWork == null) importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    }
                    EntryRow("导出阅读笔记", "将选中段落、笔记和原文链接保存为 Markdown", Glyph.NOTES) {
                        if (backupWork == null) exportNotes.launch("文库阅读笔记.md")
                    }
                }
            }
            if (page == "关于") item("about") {
                AboutSection(
                    version = model.appUpdates.currentVersion,
                    openDocument = { aboutDocument = it },
                    checkUpdates = { showAppUpdate = true }
                ) {
                    SettingSwitch(prefs.checkApp, "自动检查应用更新", "每天最多检查一次。发现新版本时提醒，不自动下载") { value -> model.action { model.settings.checkApp(value) } }
                    if (prefs.checkApp) {
                        SettingSwitch(prefs.checkWifi, "仅在 Wi-Fi 下自动检查", "手动检查不受限制") { value -> model.action { model.settings.checkWifi(value) } }
                        if (prefs.checkedAt > 0) Text("上次尝试检查　" +
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                .format(java.util.Date(prefs.checkedAt)), style = MaterialTheme.typography.bodySmall)
                        if (prefs.ignoredVersion.isNotBlank()) TextButton(onClick = {
                            model.action { model.settings.ignoreVersion("") }
                        }) { Text("恢复提醒 ${prefs.ignoredVersion}") }
                    }
                }
            }
        }
    }

    aboutDocument?.let { document ->
        AboutDocumentDialog(document, onDismiss = { aboutDocument = null })
    }
    if (showAppUpdate) AppUpdateDialog(model.appUpdates, onDismiss = { showAppUpdate = false })
    if (clearWebDialog) {
        AlertDialog(
            onDismissRequest = { clearWebDialog = false },
            title = { Text(stringResource(R.string.original_page_clear_data)) },
            text = { Text(stringResource(R.string.original_page_clear_data_details), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    clearWebDialog = false
                    clearingWeb = true
                    model.action {
                        try {
                            clearOriginalPageData(context)
                            model.notice(originalPageDataCleared)
                        } finally { clearingWeb = false }
                    }
                }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { clearWebDialog = false }) { Text("取消") } }
        )
    }
    if (adding) SourceDialog(dismiss = { adding = false }) { title, url, local ->
        adding = false
        model.action {
            val new = model.mirrors.add(title, url, local)
            model.notice("已添加 ${new.title}")
        }
    }
    if (opening) {
        var input by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { opening = false }, title = { Text("打开文库链接") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(input, { input = it.take(3_000) }, label = { Text("链接地址") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                        trailingIcon = { if (input.isNotEmpty()) IconAction(Glyph.CLOSE, "清空链接") { input = "" } },
                        minLines = 2, maxLines = 4)
                    Text("可粘贴中文文库主站或已添加镜像的链接。", Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = {
                model.action {
                    val ref = model.mirrors.fromSharedText(input)
                    if (ref == null) model.notice("无法识别文库链接")
                    else {
                        opening = false
                        open(DocumentRoute(ref.path, ref.anchor))
                    }
                }
            }, enabled = input.isNotBlank()) { Text("打开") } },
            dismissButton = { TextButton(onClick = { opening = false }) { Text("取消") } }
        )
    }
    backup?.let { incoming ->
        AlertDialog(
            onDismissRequest = { backup = null }, title = { Text("恢复书架") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("收藏" to incoming.favorites.size, "书签与笔记" to incoming.bookmarks.size,
                        "阅读进度" to incoming.positions.size).forEach { (name, count) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            Text("$count 条", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Text("合并会保留本机其他记录，重复的记录只保留较新的一份。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = {
                backup = null
                workOnBackup("正在恢复阅读记录") { model.library.merge(incoming); model.notice("备份恢复完成") }
            }) { Text("合并记录") } },
            dismissButton = { TextButton(onClick = { backup = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun SourceDialog(dismiss: () -> Unit, submit: (String, String, Boolean) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var local by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("添加镜像") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(60) }, label = { Text("显示名称") }, singleLine = true)
                OutlinedTextField(url, { url = it.take(600) }, label = { Text("镜像地址") }, placeholder = { Text("https://example.org/") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                    singleLine = true)
                SettingSwitch(local, "信任局域网地址", "仅适用于此镜像，使用 HTTPS 直连") { local = it }
            }
        },
        confirmButton = { TextButton(onClick = { submit(title, url, local) }, enabled = url.isNotBlank()) { Text("检测并添加") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }
    )
}

@Composable
private fun MirrorOption(
    source: Source, result: ProbeResult?, status: ProbeStatus, stale: Boolean, selected: Boolean,
    choose: () -> Unit, probe: () -> Unit, remove: () -> Unit, allowLocalNetwork: (Boolean) -> Unit
) {
    val latency = result?.homeMillis?.let { "，$it ms" }.orEmpty()
    val homeLatency = result?.homeMillis?.let { "，首页 $it ms" }.orEmpty()
    val label = when (status) {
        ProbeStatus.UNTESTED -> "待检测"
        ProbeStatus.CHECKING -> "检测中"
        ProbeStatus.AVAILABLE -> if (stale) "可能较旧$latency" else "可用$latency"
        ProbeStatus.SLOW -> "响应较慢$latency"
        ProbeStatus.TIMEOUT -> "首页连接超时"
        ProbeStatus.OFFLINE -> "设备未联网"
        ProbeStatus.SAMPLE_MISSING -> "缺少样本文献$homeLatency"
        ProbeStatus.SAMPLE_TIMEOUT -> "样本检测超时$homeLatency"
        ProbeStatus.WRONG_CONTENT -> if (result?.problem != null) "首页内容异常" else "样本文献内容异常$homeLatency"
        ProbeStatus.INCOMPLETE -> when {
            result?.sampleProblem != null -> "样本未确认，${result.sampleProblem.label}$homeLatency"
            result?.problem == ConnectionIssue.MISSING -> "缺少中文首页"
            else -> result?.problem?.label ?: "检测未完成"
        }
        ProbeStatus.FAILED -> result?.problem?.label ?: "检测失败"
    }
    val checked = if (status == ProbeStatus.CHECKING || result == null) "" else
        "检测于 " + friendlyDate(Instant.ofEpochMilli(result.checkedAt).toString())
    val detail = if (status == ProbeStatus.SLOW && stale) "$checked，内容可能较旧" else checked
    PreferenceRow(source.title, detail, detail = { MirrorStatus(status, label, stale) }) {
        IconAction(Glyph.REFRESH, "检测 ${source.title}", status != ProbeStatus.CHECKING && status != ProbeStatus.OFFLINE, probe)
        if (source.custom) IconAction(Glyph.CLOSE, "移除 ${source.title}", status != ProbeStatus.CHECKING, remove)
        RadioButton(selected, choose)
    }
    if (source.custom) {
        SettingSwitch(source.allowLocalNetwork, "信任局域网地址", "仅适用于此镜像，使用 HTTPS 直连",
            enabled = status != ProbeStatus.CHECKING, change = allowLocalNetwork)
    }
}

@Composable
private fun MirrorStatus(status: ProbeStatus, label: String, stale: Boolean) {
    val glyph = when (status) {
        ProbeStatus.AVAILABLE -> if (stale) Glyph.WARNING else Glyph.CHECK
        ProbeStatus.SLOW, ProbeStatus.SAMPLE_TIMEOUT -> Glyph.CLOCK
        ProbeStatus.TIMEOUT, ProbeStatus.FAILED -> Glyph.CLOSE
        ProbeStatus.SAMPLE_MISSING -> Glyph.FIND
        ProbeStatus.OFFLINE -> Glyph.OFFLINE
        ProbeStatus.WRONG_CONTENT, ProbeStatus.INCOMPLETE -> Glyph.WARNING
        ProbeStatus.UNTESTED, ProbeStatus.CHECKING -> Glyph.REFRESH
    }
    val dark = LocalAppDark.current
    val colors = when {
        status in setOf(ProbeStatus.TIMEOUT, ProbeStatus.FAILED, ProbeStatus.WRONG_CONTENT) ->
            if (dark) Color(0xFFFFB5AC) to Color(0xFF4A2927) else Color(0xFF923831) to Color(0xFFFAE2DF)
        status in setOf(ProbeStatus.SLOW, ProbeStatus.INCOMPLETE, ProbeStatus.SAMPLE_MISSING, ProbeStatus.SAMPLE_TIMEOUT) || stale ->
            if (dark) Color(0xFFF0C78C) to Color(0xFF443525) else Color(0xFF81521F) to Color(0xFFF9E9CC)
        status == ProbeStatus.AVAILABLE ->
            if (dark) Color(0xFFA7DDB8) to Color(0xFF263B30) else Color(0xFF286142) to Color(0xFFDFEFE2)
        else -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
    }
    Surface(Modifier.padding(vertical = 4.dp), shape = MaterialTheme.shapes.small, color = colors.second, contentColor = colors.first) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (status == ProbeStatus.CHECKING) {
                CircularProgressIndicator(Modifier.size(14.dp), color = colors.first, strokeWidth = 2.dp)
            } else GlyphIcon(glyph, size = 15.dp, color = colors.first)
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun SettingSwitch(
    value: Boolean, title: String, description: String, icon: Glyph? = null,
    enabled: Boolean = true, change: (Boolean) -> Unit
) {
    PreferenceRow(title, description, icon = icon,
        modifier = Modifier.toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change)) {
        Switch(value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun PreferenceRow(
    title: String, description: String, modifier: Modifier = Modifier, icon: Glyph? = null,
    detail: @Composable (() -> Unit)? = null, actions: @Composable () -> Unit
) {
    Row(modifier.fillMaxWidth().heightIn(min = 66.dp).padding(horizontal = if (icon != null) 12.dp else 8.dp,
        vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            GlyphIcon(icon, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail?.invoke()
            if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.horizontalControl(), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
internal fun SettingsHeading(label: String) {
    Text(label, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(horizontal = 5.dp, vertical = 4.dp), content = content)
    }
}

@Composable
private fun AppAppearance(model: LibraryModel, prefs: ReadingSettings) {
    val dynamic = Build.VERSION.SDK_INT >= 31 && prefs.dynamic
    SettingsHeading("显示模式")
    SettingsGroup {
        LibraryTabs(DisplayMode.entries.map { it.label }, prefs.display.label) { label ->
            model.action { model.settings.display(DisplayMode.entries.first { it.label == label }) }
        }
        SettingSwitch(prefs.contrast, "增强对比度", "加深文字与控件的明暗差别") { model.action { model.settings.contrast(it) } }
    }
    SettingsHeading("主题颜色")
    SettingsGroup {
        if (Build.VERSION.SDK_INT >= 31) {
            SettingSwitch(dynamic, "壁纸取色", "使用系统动态配色，保留阅读纸张") { model.action { model.settings.dynamic(it) } }
        }
        Accent.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { choice ->
                    val active = !dynamic && choice == prefs.accent
                    val swatch = Color(if (LocalAppDark.current) choice.night else choice.day)
                    Surface(onClick = { model.action { model.settings.accent(choice) } },
                        modifier = Modifier.weight(1f).semantics { selected = active }, shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Surface(shape = CircleShape, color = swatch) {
                                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                                    if (active) GlyphIcon(Glyph.CHECK, null, 19.dp,
                                        if (LocalAppDark.current) Color.Black else Color.White)
                                }
                            }
                            Text(choice.label, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
    SettingsHeading("动态效果")
    SettingsGroup {
        LibraryTabs(Motion.entries.map { it.label }, prefs.motion.label) { label ->
            model.action { model.settings.motion(Motion.entries.first { it.label == label }) }
        }
        Text("控制页面切换、列表和翻页动效。系统关闭动画时优先遵循系统设置。",
            Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsHeading("封面样式")
    SettingsGroup {
        LibraryTabs(CoverStyle.entries.map { it.label }, prefs.coverStyle.label) { label ->
            model.action { model.settings.coverStyle(CoverStyle.entries.first { it.label == label }) }
        }
    }
}

@Composable
fun AppearanceOptions(model: LibraryModel, preferences: ReadingSettings) {
    val choices = listOf(Appearance.SYSTEM, Appearance.WHITE, Appearance.LIGHT, Appearance.PAPER,
        Appearance.GREEN, Appearance.GRAY, Appearance.DARK, Appearance.BLACK, Appearance.CUSTOM)
    choices.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { choice ->
                val palette = readerColors(preferences.copy(appearance = choice), LocalAppDark.current)
                val active = preferences.appearance == choice
                Surface(onClick = { model.action { model.settings.appearance(choice) } },
                    modifier = Modifier.weight(1f).semantics { selected = active }, color = Color(palette.paper.toColorInt()),
                    contentColor = Color(palette.ink.toColorInt()), shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(if (active) 2.dp else 1.dp,
                        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        if (active) GlyphIcon(Glyph.CHECK, null, 16.dp, Color(palette.ink.toColorInt()))
                        Text(choice.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, false))
                    }
                }
            }
        }
    }
    if (preferences.appearance == Appearance.CUSTOM) {
        val papers = listOf("象牙", "浅杏", "竹青", "雾蓝")
        val inks = listOf("墨黑", "棕褐", "松绿", "深蓝")
        Text("纸张", style = MaterialTheme.typography.labelLarge)
        LibraryTabs(papers, papers[preferences.customPaper]) { label -> model.action { model.settings.paper(papers.indexOf(label)) } }
        Text("墨色", style = MaterialTheme.typography.labelLarge)
        LibraryTabs(inks, inks[preferences.customInk]) { label -> model.action { model.settings.ink(inks.indexOf(label)) } }
    }
}

@Composable
fun TypographyOptions(model: LibraryModel, preferences: ReadingSettings) {
    val palette = LocalReaderColors.current
    Surface(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Color(palette.paper.toColorInt()),
        contentColor = Color(palette.ink.toColorInt()), shape = RoundedCornerShape(12.dp)) {
        val context = LocalContext.current
        val face = when (preferences.font) {
            ReaderFont.SANS -> FontFamily.SansSerif
            ReaderFont.SERIF -> FontFamily.Serif
            ReaderFont.KAI -> produceState<FontFamily>(FontFamily.Serif, context.assets) {
                value = withContext(Dispatchers.IO) {
                    FontFamily(android.graphics.Typeface.createFromAsset(context.assets, "fonts/LXGWWenKaiLite-Regular.ttf"))
                }
            }.value
        }
        Text("哲学家们只是用不同的方式解释世界，问题在于改变世界。",
            Modifier.padding(horizontal = preferences.margin.dp, vertical = 12.dp), fontFamily = face,
            fontSize = preferences.fontSize.sp, lineHeight = (preferences.fontSize * preferences.lineHeight / 100f).sp,
            maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    LibraryTabs(listOf("连续滚动", "横向分页"), if (preferences.paged) "横向分页" else "连续滚动") {
        model.action { model.settings.paged(it == "横向分页") }
    }
    LibraryTabs(ReaderFont.entries.map { it.label }, preferences.font.label) { label ->
        model.action { model.settings.font(ReaderFont.entries.first { it.label == label }) }
    }
    SliderSetting("字号", preferences.fontSize, 12..34, "sp") { model.action { model.settings.fontSize(it) } }
    SliderSetting("行距", preferences.lineHeight, 130..230, "%") { model.action { model.settings.lineHeight(it) } }
    SliderSetting("段距", preferences.paragraphSpacing, 25..140, "%") { model.action { model.settings.paragraphSpacing(it) } }
    SliderSetting("页边距", preferences.margin, 10..42, "dp") { model.action { model.settings.margin(it) } }
    SettingsHeading("文字选择")
    LibraryTabs(listOf("文库菜单", "系统菜单"), if (preferences.librarySelection) "文库菜单" else "系统菜单") {
        model.action { model.settings.librarySelection(it == "文库菜单") }
    }
    Text("长按 HTML 或 EPUB 正文选取文字。文库菜单可临时切换到系统菜单。",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsHeading("阅读操作")
    SettingSwitch(preferences.tapEdges, "点按两侧翻屏", if (preferences.paged) "轻点正文左侧翻到上一页、右侧翻到下一页" else "轻点正文左侧向前、右侧向后，保留一行上下文") { value -> model.action { model.settings.tapEdges(value) } }
    SettingSwitch(preferences.autoHideTools, "上滑隐藏工具栏", "向上滑动阅读时自动收起，轻点正文中间恢复") { value -> model.action { model.settings.autoHideTools(value) } }
    SettingSwitch(preferences.firstLineIndent, "首行缩进", "正文段落缩进两个字") { value -> model.action { model.settings.firstLineIndent(value) } }
    SettingSwitch(preferences.showStatus, "沉浸阅读信息", "收起工具栏后显示时间、进度和电量") { value -> model.action { model.settings.showStatus(value) } }
    Text("大屏行宽", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.horizontalControl().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingWidth.entries.forEach { width ->
            FilterChip(preferences.readingWidth == width, { model.action { model.settings.readingWidth(width) } }, { Text(width.label) })
        }
    }
}

@Composable
fun SliderSetting(title: String, current: Int, range: IntRange, unit: String, update: (Int) -> Unit) {
    var draft by remember(current) { mutableFloatStateOf(current.toFloat()) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text("${draft.roundToInt()} $unit", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    ReadingSlider(
        value = draft, onValueChange = { draft = it },
        modifier = Modifier.fillMaxWidth().horizontalControl().semantics { contentDescription = title }, valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChangeFinished = { update(draft.roundToInt()) }
    )
}

/** Keep Material's keyboard, touch and accessibility handling for all reading controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingSlider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier,
    valueRange: ClosedFloatingPointRange<Float>, onValueChangeFinished: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val rail = MaterialTheme.colorScheme.outlineVariant
    Slider(value, onValueChange, modifier, valueRange = valueRange, onValueChangeFinished = onValueChangeFinished,
        thumb = { Box(Modifier.size(18.dp).background(accent, CircleShape)) },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val fraction = ((state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                val right = size.width - left
                val start = Offset(left, center.y)
                drawLine(rail, start, Offset(right, center.y), size.height, StrokeCap.Round)
                drawLine(accent, start, Offset(left + (right - left) * fraction, center.y), size.height, StrokeCap.Round)
            }
        })
}
