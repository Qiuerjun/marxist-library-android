package app.marxistlibrary.reader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import app.marxistlibrary.reader.settings.CoverStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.DownloadItem
import app.marxistlibrary.reader.DownloadTask
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.catalog.PageFormat
import kotlinx.coroutines.flow.map
import app.marxistlibrary.reader.sources.ArchiveRef
import java.time.Instant

@Composable
fun ShelfScreen(model: LibraryModel, open: (DocumentRoute) -> Unit, task: (Int) -> Unit, settings: () -> Unit) {
    val favorites by model.library.favorites.collectAsStateWithLifecycle(initialValue = null)
    val recent by model.library.history.collectAsStateWithLifecycle(initialValue = null)
    val marks by model.library.bookmarks.collectAsStateWithLifecycle(initialValue = null)
    val downloads by model.downloads.tasks.collectAsStateWithLifecycle(initialValue = null)
    val transfers by model.downloads.transfers.collectAsStateWithLifecycle()
    val tabs = listOf("收藏", "书签与笔记", "最近阅读", "下载")
    var selected by rememberSaveable { mutableStateOf(tabs.first()) }
    var typeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val paths = when (selected) {
        "收藏" -> favorites.orEmpty().map { it.path }
        "书签与笔记" -> marks.orEmpty().map { it.path }
        "最近阅读" -> recent.orEmpty().map { it.path }
        else -> downloads.orEmpty().map { it.root }
    }.toSet()
    val formats = shelfFormats(model, paths)
    fun type(path: String) = (formats[path] ?: PageFormat.fromPath(path)).label
    fun matches(path: String) = typeFilter == null || type(path) == typeFilter
    val grid by model.settings.gridView.collectAsStateWithLifecycle(initialValue = false)
    val books = selected == "收藏" || selected == "最近阅读"
    Column(Modifier.fillMaxSize()) {
        Toolbar("书架", actions = {
            if (books) IconAction(if (grid) Glyph.TOC else Glyph.GRID, if (grid) "切换列表" else "切换封面") {
                model.action { model.settings.gridView(!grid) }
            }
            IconAction(Glyph.SETTINGS, "设置与备份", action = settings)
        })
        Box(Modifier.padding(horizontal = 12.dp)) {
            LibraryTabs(tabs, selected) { name ->
                selected = name
                typeFilter = null
            }
        }
        if (paths.isNotEmpty()) {
            var expanded by remember(selected) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                val count = when (selected) {
                    "收藏" -> favorites.orEmpty().count { matches(it.path) }
                    "最近阅读" -> recent.orEmpty().count { matches(it.path) }
                    "书签与笔记" -> marks.orEmpty().count { matches(it.path) }
                    else -> downloads.orEmpty().count { matches(it.root) }
                }
                Text("共 $count 项", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Box {
                    TextButton(onClick = { expanded = true }) {
                        Text(typeFilter ?: "全部类型")
                        GlyphIcon(Glyph.SETTINGS, "筛选类型", 16.dp, MaterialTheme.colorScheme.primary)
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        (listOf(null) + PageFormat.entries.map { it.label }).forEach { label ->
                            DropdownMenuItem(text = { Text(label ?: "全部类型") }, onClick = {
                                typeFilter = label
                                expanded = false
                            }, trailingIcon = { if (label == typeFilter) GlyphIcon(Glyph.CHECK) })
                        }
                    }
                }
            }
        }
        if (grid && books && paths.any(::matches)) {
            val preferences by model.preferences.collectAsStateWithLifecycle()
            val showImage = preferences.coverStyle == CoverStyle.SOURCE_IMAGE
            LazyVerticalGrid(columns = GridCells.Adaptive(136.dp), modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                if (selected == "收藏") {
                    items(favorites.orEmpty().filter { matches(it.path) }, key = { "favorite-" + it.key }) { item ->
                        CoverTile(model, showImage, item.path, item.title, item.author.ifBlank { type(item.path) },
                            { open(DocumentRoute(item.path, item.anchor, title = item.title)) }, "取消收藏") {
                            model.action { model.library.favorite(ArchiveRef(item.path, item.anchor), item.title, item.author, false) }
                        }
                    }
                } else {
                    items(recent.orEmpty().filter { matches(it.path) }, key = { "recent-" + it.edition }) { item ->
                        val info = rememberResumeInfo(model, item)
                        val detail = listOfNotNull(item.progress?.let { "$it%" }, if (info.chapter) item.title else null)
                            .joinToString(" · ").ifBlank { item.quote.takeIf { it.startsWith("第 ") && it.endsWith(" 页") }
                                ?: friendlyDate(Instant.ofEpochMilli(item.updatedAt).toString()) }
                        CoverTile(model, showImage, info.coverPath, info.title, detail,
                            { open(DocumentRoute.from(item)) }, "移除最近阅读") {
                            model.action { model.library.removePosition(item.edition) }
                        }
                    }
                }
            }
        } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
            if (paths.isNotEmpty() && paths.none(::matches)) {
                item { MessagePanel("没有这个类型的文献", "可以切换筛选条件") }
            }
            when (selected) {
                "收藏" -> {
                    val known = favorites
                    if (known == null) item { LoadingPanel("正在读取收藏") }
                    else if (known.isEmpty()) item { MessagePanel("书架还没有收藏", "在目录或阅读器中点按收藏，将作品保存到这里") }
                    items(known.orEmpty().filter { matches(it.path) }, key = { it.key }) { item ->
                        ShelfRow(item.title, item.author, Glyph.BOOK, type(item.path),
                            open = { open(DocumentRoute(item.path, item.anchor, title = item.title)) },
                            menu = listOf("取消收藏" to {
                                model.action { model.library.favorite(ArchiveRef(item.path, item.anchor), item.title, item.author, false) }
                            }))
                    }
                }
                "书签与笔记" -> {
                    val known = marks
                    if (known == null) item { LoadingPanel("正在读取书签和笔记") }
                    else if (known.isEmpty()) item { MessagePanel("还没有书签", "阅读时可保存书签，也可选中文字添加高亮和笔记") }
                    else item {
                        AssistChip(onClick = settings, label = { Text("导出笔记与备份") }, leadingIcon = { GlyphIcon(Glyph.LINK, size = 16.dp) })
                    }
                    items(known.orEmpty().filter { matches(it.path) }, key = { it.id }) { item ->
                        val markType = when {
                            item.note.isNotBlank() -> "笔记"
                            item.selection.isNotBlank() -> "高亮"
                            else -> "书签"
                        }
                        ShelfRow(item.title, item.note.ifBlank { item.selection }.ifBlank { item.quote }, Glyph.MARK,
                            "${type(item.path)} · $markType",
                            open = { open(DocumentRoute.from(item)) },
                            menu = listOf(
                                "编辑笔记" to { editingId = item.id },
                                "删除" to { model.action { model.library.removeMark(item.id) } }
                            ))
                    }
                }
                "最近阅读" -> {
                    val known = recent
                    if (known == null) item { LoadingPanel("正在读取最近阅读") }
                    else if (known.isEmpty()) item { MessagePanel("还没有阅读记录", "从文库打开一篇作品，阅读位置会自动保存") }
                    items(known.orEmpty().filter { matches(it.path) }, key = { it.edition }) { item ->
                        val info = rememberResumeInfo(model, item)
                        val date = friendlyDate(Instant.ofEpochMilli(item.updatedAt).toString())
                        val detail = listOfNotNull(if (info.chapter) item.title else null, item.progress?.let { "$it%" }, date)
                        ShelfRow(info.title, detail.joinToString(" · "), Glyph.BOOK, type(item.path),
                            open = { open(DocumentRoute.from(item)) },
                            menu = listOf("移除最近阅读" to { model.action { model.library.removePosition(item.edition) } }))
                    }
                }
                else -> {
                    val known = downloads
                    if (known == null) item { LoadingPanel("正在读取离线下载") }
                    else if (known.isEmpty()) item { MessagePanel("还没有下载", "下载文献后，可在离线时从这里打开") }
                    items(known.orEmpty().filter { matches(it.root) }, key = { it.id }) { item ->
                        val current = transfers[item.id]?.takeIf { item.state == "RUNNING" && it.generation == item.generation }
                        val percent = current?.archive?.fraction?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
                        val detail = current?.let { it.archive.stage.label + percent } ?: downloadLabel(item)
                        EntryRow(item.title, detail, Glyph.DOWNLOAD, type = type(item.root)) { task(item.id) }
                    }
                }
            }
        }
    }
    editingId?.let { id -> marks?.find { it.id == id } }?.let { bookmark ->
        NoteDialog("编辑笔记", initial = bookmark.note, dismiss = { editingId = null }) { draft ->
            model.action { model.library.editMark(bookmark, draft) }
            editingId = null
        }
    }
}

@Composable
private fun CoverTile(
    model: LibraryModel, showImage: Boolean, path: String, title: String, detail: String,
    open: () -> Unit, action: String, remove: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Surface(onClick = open) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BookCover(title, Modifier.size(104.dp, 134.dp), cover = if (showImage) sourceCover(model.archive, path, cachedOnly = true) else null)
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconAction(Glyph.MORE, "更多操作") { expanded = true }
                    DropdownMenu(expanded, { expanded = false }) {
                        DropdownMenuItem(text = { Text(action) }, onClick = { expanded = false; remove() })
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfRow(
    title: String, detail: String, icon: Glyph, type: String, open: () -> Unit, menu: List<Pair<String, () -> Unit>>
) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { EntryRow(title, detail, icon, type = type, onClick = open) }
        Column {
            IconAction(Glyph.MORE, "更多操作") { expanded = true }
            DropdownMenu(expanded, { expanded = false }) {
                menu.forEach { (label, action) -> DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; action() }) }
            }
        }
    }
}

@Composable
private fun shelfFormats(model: LibraryModel, paths: Set<String>): Map<String, PageFormat> =
    produceState<Map<String, PageFormat>>(emptyMap(), model, paths) {
        value = model.archive.documentFormats(paths)
    }.value

@Composable
fun DownloadScreen(model: LibraryModel, id: Int, back: () -> Unit, open: (DocumentRoute) -> Unit) {
    val context = LocalContext.current
    val lookup by remember(model, id) { model.downloads.task(id).map { it to true } }
        .collectAsStateWithLifecycle(initialValue = null to false)
    val items by remember(model, id) { model.downloads.items(id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val transfers by model.downloads.transfers.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Toolbar("离线下载", back)
        val (entry, checked) = lookup
        if (entry == null) {
            if (checked) MessagePanel("暂无此下载任务")
            else LoadingPanel("正在读取下载任务")
            return
        }
        val formats = shelfFormats(model, items.mapTo(mutableSetOf(entry.root)) { it.path })
        fun type(path: String) = (formats[path] ?: PageFormat.fromPath(path)).label
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(entry.title, style = MaterialTheme.typography.headlineMedium)
                Text("${type(entry.root)} · ${downloadLabel(entry)}", Modifier.padding(top = 8.dp, bottom = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (entry.total > 0) Crossfade(entry.state == "COMPLETED", animationSpec = tween(220)) { done ->
                    if (done) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlyphIcon(Glyph.CHECK, color = MaterialTheme.colorScheme.primary)
                        Text("已保存到本机", style = MaterialTheme.typography.labelLarge)
                    } else LinearProgressIndicator(
                        progress = { (entry.count.toFloat() / entry.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val active = transfers[id]?.takeIf { entry.state == "RUNNING" && it.generation == entry.generation }
                if (active != null) {
                    ArchiveLoadingPanel(active.archive, item = active.title)
                    if (active.savedBytes > 0) {
                        val saved = android.text.format.Formatter.formatShortFileSize(context, active.savedBytes)
                        Text("本任务已保存 $saved", style = MaterialTheme.typography.bodySmall)
                    }
                }
                else if (entry.state == "RUNNING") LoadingPanel("正在准备文献")
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (entry.state) {
                        "RUNNING", "QUEUED", "WAITING" -> {
                            Button(onClick = { model.action { model.downloads.pause(id) } }) { Text("暂停") }
                            TextButton(onClick = { model.action { model.downloads.pause(id, cancel = true) } }) { Text("取消任务") }
                        }
                        "COMPLETED" -> {
                            val target = entry.offlineRoute(items)
                            Button(enabled = target != null, onClick = { target?.let(open) }) { Text("离线阅读") }
                        }
                        else -> Button(onClick = { model.action { model.downloads.resume(id) } }) { Text("继续或重试") }
                    }
                    TextButton(onClick = {
                        model.action { model.downloads.remove(id); model.notice("已移除下载") }
                        back()
                    }) { Text("移除下载") }
                }
            }
            items(items, key = { it.path }) { item ->
                val ready = item.digest.isNotBlank()
                if (ready) {
                    EntryRow(item.title, item.error.ifBlank { "已离线保存" }, Glyph.CHECK, type = type(item.path)) {
                        open(DocumentRoute(item.path, edition = entry.root, title = item.title))
                    }
                } else {
                    Text(item.title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                    Text(item.error.ifBlank { "等待下载" }, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// A chapter selection does not pin the parent directory. It can be evicted while the book is offline.
internal fun DownloadTask.offlineRoute(items: List<DownloadItem>): DocumentRoute? {
    val saved = items.filter { it.taskId == id && it.digest.isNotBlank() }
    val first = saved.firstOrNull { it.path == root } ?: saved.firstOrNull() ?: return null
    return DocumentRoute(first.path, edition = root, title = if (first.path == root) title else first.title)
}

private fun downloadLabel(task: DownloadTask): String {
    val state = when (task.state) {
        "QUEUED" -> "排队中"
        "WAITING" -> "等待继续"
        "RUNNING" -> "下载中"
        "PAUSED" -> "已暂停"
        "CANCELLED" -> "已取消"
        "PARTIAL" -> "部分完成"
        "COMPLETED" -> "已完成"
        else -> "下载失败"
    }
    return listOf(state, "${task.count} / ${task.total} 个页面", task.error).filter(String::isNotBlank).joinToString(" · ")
}
