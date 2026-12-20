package app.marxistlibrary.reader.excerpt

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.graphics.toColorInt
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.settings.ReaderFont
import app.marxistlibrary.reader.shareText
import app.marxistlibrary.reader.ui.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

internal fun copyWords(context: android.content.Context, words: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        .setPrimaryClip(android.content.ClipData.newPlainText("文库摘录", words))
}

@Composable
internal fun ExcerptStudio(model: LibraryModel) {
    val selected by model.excerpt.collectAsStateWithLifecycle()
    val item = selected ?: return
    key(item) {
        val defaults by produceState<PrintStyle?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching { Json.decodeFromString<PrintStyle>(model.settings.printStyle().orEmpty()) }.getOrDefault(PrintStyle())
            }
        }
        defaults?.let { Editor(model, item, it) }
    }
}

@Composable
private fun Editor(model: LibraryModel, item: Excerpt, defaults: PrintStyle) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<PrintStyle, String>(
        save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) }
    )) { mutableStateOf(defaults) }
    var personal by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<Personal, String>(
        save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) }
    )) { mutableStateOf(Personal()) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var panel by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf("") }
    val busy = progress.isNotEmpty()
    val pages by key(style, personal) { produceState<PrintPages?>(null) {
        message = ""
        delay(95)
        try {
            value = withContext(Dispatchers.Default) { PrintPages(context, item, style, personal) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { message = error.message ?: "无法生成预览" }
    } }
    val index = page.coerceIn(0, (pages?.count ?: 1) - 1)
    val book = pages
    val image by produceState<Bitmap?>(null, book, index) {
        if (book != null) value = withContext(Dispatchers.Default) { book.draw(index, 720) }
    }
    fun store() {
        val current = Json.encodeToString(style)
        model.action { model.settings.printStyle(current) }
    }
    fun close() {
        if (busy) return
        if (panel.isNotEmpty()) panel = "" else {
            store()
            model.excerpt.value = null
        }
    }
    fun output(share: Boolean, uri: Uri? = null) {
        if (book == null || busy) return
        progress = "正在生成图片"
        store()
        scope.launch {
            try {
                val send = withContext(Dispatchers.IO) {
                    book.output(context, share, uri) { n -> launch(Dispatchers.Main) { progress = "正在生成 $n / ${book.count}" } }
                }
                if (send != null) context.startActivity(Intent.createChooser(send, "分享书摘"))
                else message = if (uri == null) "已保存到相册「文库书摘」" else "已保存到所选位置"
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                message = if (error is IllegalArgumentException && book.count > 60) error.message.orEmpty()
                    else if (share) "分享失败，请尝试保存图片" else "未完整保存，请检查可用空间后重试"
            } finally { progress = "" }
        }
    }
    val zip = (book?.count ?: 1) > 1
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(if (zip) "application/zip" else "image/png")) {
        if (it != null) output(false, it)
    }
    val colors = MaterialTheme.colorScheme
    val tabs = listOf("版式", "文字", "出处", "画幅")
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
                val landscape = maxWidth > maxHeight && maxWidth >= 540.dp
                val proof: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier.background(colors.surfaceContainerHighest), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                            val bitmap = image
                            if (bitmap != null && (book != null || message.isBlank())) {
                                val tall = bitmap.height > bitmap.width * 2
                                val view = if (tall) Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()
                                    else Modifier.fillMaxSize()
                                Image(bitmap.asImageBitmap(), "书摘预览，第 ${index + 1} 张，${item.title}",
                                    view, contentScale = if (tall) ContentScale.FillWidth else ContentScale.Fit)
                            } else if (message.isEmpty()) CircularProgressIndicator()
                        }
                        if (book != null && book.count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                            IconAction(Glyph.BACK, "上一张", index > 0) { page = index - 1 }
                            Text("${index + 1} / ${book.count}", Modifier.padding(horizontal = 10.dp))
                            IconAction(Glyph.NEXT, "下一张", index + 1 < book.count) { page = index + 1 }
                        }
                    }
                }
                val controls: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier.padding(horizontal = 18.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                        if (message.isNotEmpty() || busy) Text(progress.ifEmpty { message }, color = colors.primary,
                            modifier = Modifier.padding(vertical = 6.dp))
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else PanelPages(panel) { shown ->
                            if (shown.isNotEmpty()) {
                                PublicationHeader(shown, ::close) { TextButton(onClick = ::close) { Text("完成") } }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Controls(shown, item, style, personal, { style = it; page = 0 },
                                        { personal = it; page = 0 }, { message = it })
                                }
                            } else {
                                LibraryTabs(tabs, "") { panel = it }
                                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                    itemVerticalAlignment = Alignment.CenterVertically) {
                                    if (item.image == null) TextButton(onClick = { panel = "引用文字" }) { Text("引用文字") }
                                    OutlinedButton(enabled = book != null, onClick = {
                                        if (Build.VERSION.SDK_INT >= 29) output(false)
                                        else runCatching { save.launch(if (zip) "文库书摘.zip" else "文库书摘.png") }
                                            .onFailure { message = "无法打开文件选择器" }
                                    }) { Text(if (Build.VERSION.SDK_INT < 29 && zip) "保存 ZIP" else "保存图片") }
                                    Button(enabled = book != null, onClick = { output(true) }) { Text("分享图片") }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconAction(Glyph.BACK, "返回", !busy) { close() }
                        Text("制作书摘", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        if (personal.note.isNotBlank()) Text("包含个人批注", color = colors.error, style = MaterialTheme.typography.labelLarge)
                    }
                    if (landscape) Row(Modifier.weight(1f)) {
                        proof(Modifier.weight(1f).fillMaxHeight())
                        controls(Modifier.weight(1f))
                    } else {
                        proof(Modifier.weight(1f))
                        controls(Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * .48f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun Controls(panel: String, item: Excerpt, style: PrintStyle, personal: Personal, change: (PrintStyle) -> Unit,
    annotate: (Personal) -> Unit, notice: (String) -> Unit) {
    val context = LocalContext.current
    when (panel) {
        "版式" -> {
            LibraryTabs(Binding.entries.map { it.label }, style.binding.label) { label ->
                change(style.binding(Binding.entries.first { it.label == label }))
            }
            FlowRow(maxItemsInEachRow = 4) {
                val swatches = listOf("FFFEFA", "FBF5E9", "DDEAE7", "E3E3E3", "212020", "203143", "642A2B")
                val names = listOf("宣纸白", "米色", "浅青", "浅灰", "墨黑", "藏蓝", "暗红")
                swatches.forEachIndexed { i, rgb ->
                    val color = Color("#$rgb".toColorInt())
                    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = names[i] }
                        .selectable(style.paper == rgb, role = Role.RadioButton) { change(style.copy(paper = rgb)) }
                        .padding(5.dp).clip(CircleShape).background(color).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (style.paper == rgb) GlyphIcon(Glyph.CHECK, color = if (i < 4) Color.Black else Color.White)
                    }
                }
            }
            var hex by remember(style.paper) { mutableStateOf(style.paper) }
            OutlinedTextField(hex, {
                hex = it.filter { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' }.take(6).uppercase()
                if (hex.length == 6 && hex.all { c -> c in "0123456789ABCDEF" }) change(style.copy(paper = hex))
            }, singleLine = true, label = { Text("自定义纸色（六位色值）") }, prefix = { Text("#") })
        }
        "文字" -> {
            if (item.image == null) {
                LibraryTabs(ReaderFont.entries.map { it.label }, style.font.label) { label ->
                    change(style.copy(font = ReaderFont.entries.first { it.label == label }))
                }
                val align = listOf("左对齐", "两端对齐", "居中")
                LibraryTabs(align, align[style.align]) { change(style.copy(align = align.indexOf(it))) }
                SliderSetting("字号", style.size, 38..72, "px") { change(style.copy(size = it)) }
                SliderSetting("行距", style.leading, 125..210, "%") { change(style.copy(leading = it)) }
                SliderSetting("段距", style.gap, 0..100, "%") { change(style.copy(gap = it)) }
                OutlinedTextField(personal.focus, { annotate(personal.copy(focus = it.take(150))) },
                    label = { Text("标记原文中的第一处匹配") }, isError = personal.focus !in item.text)
                if (personal.focus.isNotBlank()) LibraryTabs(Emphasis.entries.map { it.label }, personal.emphasis.label) { label ->
                    annotate(personal.copy(emphasis = Emphasis.entries.first { it.label == label }))
                }
            }
            OutlinedTextField(personal.note, { annotate(personal.copy(note = it.take(10000))) },
                label = { Text("我的批注（另页标明，限本次）") }, modifier = Modifier.fillMaxWidth())
            if (item.note.isNotBlank()) TextButton(onClick = { annotate(personal.copy(note = item.note)) }) { Text("带入已有笔记") }
        }
        "出处" -> {
            LibraryTabs(Credit.entries.map { it.label }, style.credit.label) { label ->
                change(style.copy(credit = Credit.entries.first { it.label == label }))
            }
            if (item.source.isNotBlank()) PublicationSwitch("附上原文来源说明", style.source) { change(style.copy(source = it)) }
            PublicationSwitch("摘录日期", style.date) { change(style.copy(date = it)) }
            PublicationSwitch("软件名称", style.brand) { change(style.copy(brand = it)) }
            if (item.url.startsWith("https://") && item.url.length <= 512) {
                PublicationSwitch("原文二维码", style.qr) { change(style.copy(qr = it)) }
                if (style.qr) Text(item.url, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(personal.signature, { annotate(personal.copy(signature = it.take(50))) }, singleLine = true,
                label = { Text("个人署名（限本次）") })
        }
        "画幅" -> {
            LibraryTabs(Ratio.entries.map { it.label }, style.ratio.label) { label ->
                change(style.copy(ratio = Ratio.entries.first { it.label == label }))
            }
            Text("图片宽 1080 像素。超出单张高度时自动分页，保存或分享时包含全部图片。")
        }
        else -> {
            LibraryTabs(Credit.entries.map { it.label }, style.credit.label) { label ->
                change(style.copy(credit = Credit.entries.first { it.label == label }))
            }
            var markdown by remember { mutableStateOf(false) }
            PublicationSwitch("Markdown 引用", markdown) { markdown = it }
            val quote = item.citation(style.credit, markdown)
            FlowRow {
                TextButton(onClick = { copyWords(context, quote); notice("引文已复制") }) { Text("复制引文") }
                Button(onClick = {
                    runCatching { shareText(context, quote, "分享引文") }.onFailure { notice("没有可用的分享应用") }
                }) { Text("分享文字") }
            }
            Text(quote, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
