package app.marxistlibrary.reader.ui

import android.content.ClipData
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.settings.CoverStyle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.export.*
import app.marxistlibrary.reader.shareText
import kotlin.math.roundToInt

@Composable
internal fun ExportDock(session: ExportSession) {
    val state by session.state.collectAsStateWithLifecycle()
    val task = state?.takeIf { it.minimized } ?: return
    TextButton(onClick = { session.minimize(false) }, Modifier.fillMaxWidth()) {
        Text(when {
            task.error.isNotBlank() -> "导出未完成，查看详情"
            task.result != null -> "文档已生成，查看并保存"
            else -> "正在导出，查看进度"
        })
    }
}

@Composable
internal fun ExportPanel(model: LibraryModel) {
    val session = model.exports
    val state by session.state.collectAsStateWithLifecycle()
    val current = state?.takeUnless { it.minimized } ?: return
    val context = LocalContext.current
    val plan = current.plan
    var linkError by remember { mutableStateOf(false) }
    val busy = current.progress.isNotBlank()
    val canHide = busy && plan != null && current.result == null
    var section by rememberSaveable { mutableStateOf("") }
    var epoch by remember { mutableIntStateOf(0) }
    var draft by rememberSaveable(plan, stateSaver = androidx.compose.runtime.saveable.Saver<ExportPlan?, Any>(
        save = { value -> value?.let {
            arrayListOf(kotlinx.serialization.json.Json.encodeToString(it.options), it.selected.toIntArray(), it.network, it.nested)
        } },
        restore = {
            val fields = it as List<*>
            plan?.copy(options = kotlinx.serialization.json.Json.decodeFromString<ExportOptions>(fields[0] as String),
                selected = (fields[1] as IntArray).toSet(), network = fields[2] as Boolean, nested = fields[3] as Boolean)
        }
    )) { mutableStateOf(plan) }
    val scroll = rememberScrollState()
    fun back() { section = "" }
    fun open(label: String) { draft = plan; section = label }
    val subpage = section.isNotEmpty() && plan != null && !busy && current.result == null
    val colors = MaterialTheme.colorScheme
    // A dismissed child must reopen the parent even on devices that hide the sheet before notifying us.
    key(epoch) {
        LibrarySheet(onDismissRequest = {
            if (subpage) {
                back()
                epoch++
            } else if (busy && plan != null) session.minimize(true) else session.close()
        }, expanded = true, onNavigateUp = if (subpage) ::back else null) {
            PanelPages(if (subpage) section else "", Modifier.fillMaxWidth().weight(1f, fill = false)
                .imePadding().padding(horizontal = 20.dp)) { shown ->
                if (shown.isNotEmpty()) {
                    val editing = draft ?: return@PanelPages
                    PublicationHeader(shown, ::back) {
                        TextButton(onClick = { session.edit(editing); back() },
                            enabled = shown != Chapters || editing.selected.isNotEmpty()) { Text("确定") }
                    }
                    if (shown == Chapters) ChapterPicker(editing) { draft = it }
                    else Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Details(shown, editing) { draft = editing.copy(options = it) }
                    }
                } else {
                    PublicationHeader(if (current.result != null) "导出预览" else "导出与分享") {
                        if (!busy && current.result == null) TextButton(onClick = {
                            linkError = runCatching { shareText(context, session.link, "分享文献") }.isFailure
                        }) {
                            GlyphIcon(Glyph.LINK, size = 18.dp, color = colors.primary)
                            Text("仅分享链接", Modifier.padding(start = 6.dp))
                        } else if (!busy) TextButton(onClick = session::close) { Text("完成") }
                    }
                    Column(Modifier.weight(1f, fill = false).fillMaxWidth().reveal(current.result != null)
                        .verticalScroll(if (busy || current.result != null || current.error.isNotEmpty()) rememberScrollState() else scroll)
                        .padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (linkError) Text("没有可用的分享应用", color = colors.error)
                        if (current.error.isNotBlank()) Text(current.error, color = colors.error)
                        when {
                            busy -> {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(current.progress)
                                if (canHide) {
                                    Text("可在主页面底栏上方查看进度", style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = { session.minimize(true) }) { Text("收起并继续") }
                                }
                                if (current.result == null) TextButton(onClick = session::close) { Text("取消") }
                            }
                            current.needNetwork -> {
                                Text("本机没有这份文献，获取后可预览并导出。将遵循仅 Wi-Fi 下载设置。")
                                Button(onClick = { session.fetch() }) { Text("联网获取文献") }
                            }
                            plan == null -> TextButton(onClick = session::close) { Text("关闭") }
                            current.result != null -> ExportPreview(session, plan, current.result, current.saved)
                            else -> ConfigureExport(model, plan, ::open)
                        }
                    }
                    if (!busy && plan != null) {
                        if (current.result != null) ExportActions(session, current.result)
                        else Button(onClick = {
                            if (!plan.raw && !plan.network && plan.missing > 0) open(Chapters) else session.generate(plan)
                        }, modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth().heightIn(min = 48.dp),
                            enabled = plan.raw || plan.selected.isNotEmpty()) {
                            Text(if (!plan.raw && !plan.network && plan.missing > 0) "确认联网或调整选章" else "生成并预览")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportPreview(session: ExportSession, plan: ExportPlan, result: ExportResult, saved: Boolean) {
    val context = LocalContext.current
    Text(result.file.name, style = MaterialTheme.typography.titleMedium)
    TextButton(onClick = { session.edit(plan) }) { Text("修改设置") }
    Text(Formatter.formatShortFileSize(context, result.file.length()) +
        if (plan.raw) "　原始文件" else "　共 ${result.count} 篇")
    if (result.warnings.isNotBlank()) Text(result.warnings, color = MaterialTheme.colorScheme.error)
    if (!plan.raw && plan.options.notes) Text("已选择附带个人高亮与笔记", color = MaterialTheme.colorScheme.error)
    if (plan.packed) {
        val entries by produceState(emptyList<String>(), result.file) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { java.util.zip.ZipFile(result.file).use { zip ->
                    zip.entries().asSequence().map { it.name }.toList()
                } }.getOrDefault(emptyList())
            }
        }
        if (entries.isNotEmpty()) PaperProof {
            Text("压缩包内容", style = MaterialTheme.typography.titleMedium)
            Text(entries.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
        }
    } else if (result.preview.isNotBlank()) PaperProof {
        Text("正文节选", color = MaterialTheme.colorScheme.primary)
        Text(result.preview, fontFamily = FontFamily.Serif, style = MaterialTheme.typography.bodyLarge)
    }
    if (saved) Text("已保存到所选位置", color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ExportActions(session: ExportSession, result: ExportResult) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf("") }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(result.mime)) {
        if (it != null) session.save(it)
    }
    if (problem.isNotBlank()) Text(problem, color = MaterialTheme.colorScheme.error)
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 0.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly) {
        Button(onClick = {
            runCatching { create.launch(result.file.name) }.onFailure { problem = "无法打开系统文件选择器" }
        }) { Text("保存到设备") }
        OutlinedButton(onClick = {
            runCatching {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", result.file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = result.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(result.file.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "分享文件"))
                session.shared(result.file)
            }.onFailure { problem = "无法分享，请保存到设备后重试" }
        }) { Text("分享文件") }
    }
}

private const val Chapters = "选择章节"
private const val Links = "原文链接"
private const val Appearance = "排版与内容"
private val ExportPlan.missing get() = if (page.format == PageFormat.DIRECTORY)
    selected.count { choices[it].ref.path !in local } else 0

@Composable
private fun ConfigureExport(model: LibraryModel, plan: ExportPlan, open: (String) -> Unit) {
    val session = model.exports
    val o = plan.options
    fun change(options: ExportOptions) = session.edit(plan.copy(options = options))
    val colors = MaterialTheme.colorScheme
    val directory = plan.page.format == PageFormat.DIRECTORY
    val pick = !plan.raw && (directory || plan.choices.size > 1)
    val showImage = model.preferences.collectAsStateWithLifecycle().value.coverStyle == CoverStyle.SOURCE_IMAGE
    val artwork = if (showImage) sourceCover(model, plan.page.ref.path, plan.page, cachedOnly = true) else null
    val missing = remember(plan.selected, plan.local) { plan.missing }
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().then(if (pick) Modifier.clickable { open(Chapters) } else Modifier)
            .padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BookCover(plan.book.name, 54.dp, 76.dp, author = plan.book.author, cover = artwork?.image)
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.padding(end = 6.dp)) {
                    Text(plan.book.name, style = MaterialTheme.typography.headlineMedium, fontSize = 21.sp)
                    if (plan.book.author.isNotBlank()) Text(plan.book.author, fontSize = 15.sp, color = colors.onSurfaceVariant)
                }
                if (pick) Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (plan.selected.isEmpty()) "选择章节" else
                            (if (plan.selected.size == plan.choices.size) "全部" else "已选") + " ${plan.selected.size} 篇",
                            color = colors.primary, style = MaterialTheme.typography.titleSmall)
                        GlyphIcon(Glyph.NEXT, color = colors.primary, size = 16.dp)
                    }
                    if (missing > 0) Text("$missing 篇需联网获取", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    val formats = when {
        plan.page.format == PageFormat.PDF || plan.original && plan.choices.isEmpty() -> listOf(Format.ORIGINAL)
        plan.original -> listOf(Format.ORIGINAL) + Format.entries.dropLast(1)
        else -> Format.entries.dropLast(1)
    }
    if (formats.size > 1) {
        ExportHeading("文件格式")
        val labels = formats.map { when (it) {
            Format.ORIGINAL -> "原件"
            Format.MARKDOWN -> "MD"
            else -> it.label
        } }
        LibraryTabs(labels, labels[formats.indexOf(o.format)]) { change(o.copy(format = formats[labels.indexOf(it)])) }
    }
    if (plan.raw) Text("保留原始 ${plan.page.format.name} 的全部内容，仅更改文件名。", color = colors.onSurfaceVariant)
    if (pick && (plan.selected.size > 1 || plan.nested)) {
        ExportHeading("章节处理")
        PackingControl(plan.packed) { change(o.copy(zip = it)) }
    }
    if (!plan.raw && !directory && plan.pictures && plan.page.details.illustrations.isNotEmpty()) {
        PublicationSwitch("允许联网补齐插图", plan.network) { session.edit(plan.copy(network = it)) }
    }
    Column {
        val naming = if (plan.raw) "文件命名" else "标题与文件名"
        PublicationOption(Glyph.NOTES, naming, plan.filename) { open(naming) }
        if (!plan.raw) {
            PublicationOption(Glyph.LINK, Links, if (o.citation == Citation.NONE) "不附加" else "附在" + o.citation.label) { open(Links) }
            PublicationOption(Glyph.TYPE, Appearance,
                if (o.format in listOf(Format.TEXT, Format.MARKDOWN)) (if (o.notes) "含笔记" else "纯文字") else o.layout.label) { open(Appearance) }
            if (o.notes) Text("此文件将包含个人高亮与笔记", color = colors.error)
        }
    }
}

@Composable
private fun PackingControl(packed: Boolean, choose: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val motion = LocalMotion.current
    val fraction = animateFloatAsState(if (packed) 1f else 0f, tween(if (motion.moves) motion.duration(185) else 0))
    val labels = listOf("合并为一份", "分章打包 ZIP")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (with(LocalDensity.current) { 142.sp.toDp() } * 2 > maxWidth) {
            LibraryTabs(labels, if (packed) labels.last() else labels.first()) { choose(it == labels.last()) }
        } else Box(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHighest).padding(4.dp)) {
            val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
            Box(Modifier.matchParentSize().graphicsLayer {
                translationX = direction * size.width * fraction.value / 2
            }) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(.5f).background(colors.primaryContainer, shape))
            }
            Row(Modifier.selectableGroup()) {
                labels.forEachIndexed { i, label ->
                    val selected = (i == 1) == packed
                    Row(Modifier.weight(1f).heightIn(min = 48.dp)
                        .tabChoice(selected, Role.RadioButton) { choose(i == 1) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        if (selected) GlyphIcon(Glyph.CHECK, size = 17.dp, color = colors.onPrimaryContainer)
                        Text(label, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportHeading(label: String) {
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, fontSize = 17.sp)
}

@Composable
private fun Details(section: String, plan: ExportPlan, change: (ExportOptions) -> Unit) {
    val o = plan.options
    when (section) {
        Links -> {
            Citation.entries.forEach { option ->
                val label = when (option) {
                    Citation.END -> "附在文末"
                    Citation.CHAPTER -> "附在章末"
                    Citation.NONE -> "不附加"
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .clip(MaterialTheme.shapes.small)
                    .selectable(option == o.citation, role = Role.RadioButton) { change(o.copy(citation = option)) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = option == o.citation, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Text("建议保留原文网址，分享前请核对文献使用条款。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Appearance -> {
            if (o.format !in listOf(Format.TEXT, Format.MARKDOWN)) PaperProof {
                Text(plan.info.title(o), fontWeight = FontWeight.Bold)
                Text("排版示例　哲学家们只是用不同的方式解释世界，问题在于改变世界。",
                    fontFamily = FontFamily.Serif, fontSize = (o.points * 1.3f).sp, lineHeight = (o.points * 1.3f * o.leading).sp)
            }
            if (o.format !in setOf(Format.TEXT, Format.MARKDOWN)) {
                Choice("排版预设", Layout.entries, o.layout, { it.label }) { change(o.copy(layout = it)) }
                if (o.layout == Layout.CUSTOM) {
                    Text("正文字号　${o.size} 磅")
                    Slider(o.size.toFloat(), { change(o.copy(size = it.roundToInt())) }, valueRange = 9f..22f, steps = 12)
                    Text("行距　${o.spacing}%")
                    Slider(o.spacing.toFloat(), { change(o.copy(spacing = it.roundToInt())) }, valueRange = 120f..220f, steps = 9)
                }
                PublicationSwitch("嵌入插图", o.illustrations) { change(o.copy(illustrations = it)) }
            }
            if (!plan.packed && (plan.nested || plan.selected.size > 1)) {
                if (o.format != Format.EPUB) PublicationSwitch("生成目录", o.contents) { change(o.copy(contents = it)) }
                if (o.format == Format.PDF || o.format == Format.WORD) PublicationSwitch("章节另起一页", o.newPage) { change(o.copy(newPage = it)) }
            }
            PublicationSwitch("在章末附上我的高亮与笔记", o.notes) { change(o.copy(notes = it)) }
        }
        else -> {
            if (!plan.raw) Rule("文档标题", o.title.ifBlank { o.titleRule },
                listOf("", "{书名}", "《{书名}》", "{作者} - {书名}", "{作者}《{书名}》", "{书名}（节选）")) { value, preset ->
                change(if (preset) o.copy(titleRule = value, title = "") else o.copy(title = value, titleRule = ""))
            }
            Rule(if (plan.packed) "压缩包文件名" else "文件名", o.pattern,
                listOf("", "{书名}", "{标题}", "{作者} - {书名}", "《{书名}》{作者}", "{标题} - {导出日期}")) { value, _ ->
                change(o.copy(pattern = value))
            }
            if (plan.packed) Rule("包内文件名", o.inner, listOf("", "{章节}", "{序号} - {章节}", "{书名} - {章节}",
                "{作者} - {章节}", "{卷名} {序号} {章节}")) { value, _ -> change(o.copy(inner = value)) }
            Text("选「自定义」可直接输入。可用 {作者}、{书名}、{导出日期}，文件名还可用 {标题}。" +
                if (plan.packed) "包内支持 {章节}、{卷名}、{序号}。" else "", style = MaterialTheme.typography.bodySmall)
            PaperProof {
                if (!plan.raw) Text(plan.info.title(o), style = MaterialTheme.typography.titleMedium)
                Text(plan.filename)
                if (plan.packed) {
                    val names = EntryNames()
                    plan.selected.sorted().take(3).forEachIndexed { i, j ->
                        Text(names.claim(plan.info.filename(o, plan.extFor(j), plan.choices[j].title, i + 1)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun ExportPlan.extFor(index: Int) =
    if (choices[index].ref.path.endsWith(".pdf", true)) "pdf" else options.format.ext

@Composable
private fun Rule(label: String, value: String, presets: List<String>, change: (String, Boolean) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(value !in presets) }
    val manual = "自定义"
    Choice(label, presets + manual, if (custom) manual else value, { it.ifBlank { "自动" } }) {
        custom = it == manual
        if (!custom) change(it, true)
    }
    if (custom) OutlinedTextField(value, { change(it.take(96), false) }, modifier = Modifier.fillMaxWidth(),
        singleLine = true, label = { Text("自定义$label") }, placeholder = { Text("留空使用自动规则") })
}

@Composable
private fun <T> Choice(label: String, values: List<T>, value: T, display: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Box {
            TextButton(onClick = { expanded = true }) {
                Text((if (value in values) display(value) else "自定义") + "　▾")
            }
            DropdownMenu(expanded, { expanded = false }) {
                values.forEach { item ->
                    DropdownMenuItem(text = { Text(display(item)) },
                        trailingIcon = { if (item == value) GlyphIcon(Glyph.CHECK, "已选择", size = 18.dp) },
                        onClick = { expanded = false; choose(item) })
                }
            }
        }
    }
}

@Composable
private fun ChapterPicker(plan: ExportPlan, change: (ExportPlan) -> Unit) {
    val directory = plan.page.format == PageFormat.DIRECTORY
    val picked = plan.selected
    fun select(value: Set<Int>) = change(plan.copy(selected = value))
    Text("已选 ${picked.size} / ${plan.choices.size} 篇", style = MaterialTheme.typography.titleMedium)
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            FlowRow {
                TextButton(onClick = { select(plan.choices.indices.toSet()) }) { Text("全选") }
                if (directory) TextButton(onClick = { select(plan.choices.indices.filterTo(mutableSetOf()) {
                    plan.choices[it].ref.path in plan.local
                }) }) { Text("仅选本机已有") }
                TextButton(onClick = { select(emptySet()) }) { Text("清空") }
            }
        }
        if (directory) item {
            PublicationSwitch("允许联网补齐缺失内容", plan.network) { change(plan.copy(network = it)) }
            if (plan.missing > 0 || plan.network) Text("${plan.missing} 篇需联网获取，遵循仅 Wi-Fi 下载设置",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PublicationSwitch("包含分卷和下级章节", plan.nested) { change(plan.copy(nested = it)) }
            if (plan.nested) Text("按目录逐级读取，最多 500 项。大型文集请分卷选择。")
            if (plan.page.digest.isBlank()) Text("仅列出本机书目，可能不全。需要完整目录时请先刷新原文。")
            if (plan.choices.size != plan.page.chapters.size) Text("同页的多个锚点按整页导出一次，外部附件请在原网页查看。")
        }
        itemsIndexed(plan.choices) { i, chapter ->
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(MaterialTheme.shapes.small).toggleable(i in picked, role = Role.Checkbox) {
                select(if (it) picked + i else picked - i)
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(i in picked, null)
                Text(chapter.title, Modifier.weight(1f).padding(horizontal = 10.dp))
                if (chapter.ref.path !in plan.local) GlyphIcon(Glyph.DOWNLOAD, "需联网获取",
                    size = 18.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
