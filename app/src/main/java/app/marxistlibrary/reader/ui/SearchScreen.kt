package app.marxistlibrary.reader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ParagraphMatch
import app.marxistlibrary.reader.openWebsite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val ResultsPerPage = 60

@Composable
fun SearchScreen(
    model: LibraryModel, open: (DocumentRoute) -> Unit, settings: () -> Unit,
    initialCollection: String = "", initialTitle: String = "", back: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf(false) }
    var author by rememberSaveable { mutableStateOf("") }
    var collection by rememberSaveable(initialCollection) { mutableStateOf(initialCollection) }
    var collectionTitle by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var filter by rememberSaveable { mutableStateOf("") }
    val catalogCount by model.archive.catalogCount.collectAsStateWithLifecycle(initialValue = 0)
    val indexedCount by model.archive.indexedDocumentCount.collectAsStateWithLifecycle(initialValue = 0)
    val indexVersion by model.settings.indexVersion.collectAsStateWithLifecycle(initialValue = 0)
    val revision = if (body) indexVersion else 0
    val coverage = if (body) indexedCount else catalogCount
    var page by remember(query, body, author, collection, coverage, revision) { mutableIntStateOf(0) }
    val readerPage = if (body) page else 0
    val active = query.isNotBlank() || !body && (author.isNotEmpty() || collection.isNotEmpty())
    var entries by remember { mutableStateOf(emptyList<CatalogEntry>()) }
    var paragraphs by remember { mutableStateOf(emptyList<ParagraphMatch>()) }
    var working by remember(query, body, author, collection, coverage, revision, readerPage) { mutableStateOf(active) }
    var failure by remember(query, body, author, collection, coverage, revision, readerPage) { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    LaunchedEffect(query, body, author, collection, page) { scroll.scrollToItem(0) }
    LaunchedEffect(query, body, author, collection, coverage, revision, readerPage) {
        failure = false
        if (active) {
            working = true
            try {
                delay(160)
                if (body) paragraphs = model.archive.findParagraphs(query, author, collection, ResultsPerPage + 1, readerPage * ResultsPerPage)
                else entries = model.archive.findCatalog(query, author, collection)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            } finally {
                working = false
            }
        }
    }
    val next = if (body) paragraphs.size > ResultsPerPage else entries.size > (page + 1) * ResultsPerPage
    Column(Modifier.fillMaxSize()) {
        Toolbar("搜索", back) { IconAction(Glyph.SETTINGS, "设置", action = settings) }
        OutlinedTextField(query, { query = it.take(180) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            label = { Text("作者、作品或关键字") }, leadingIcon = { GlyphIcon(Glyph.FIND) },
            trailingIcon = { if (query.isNotBlank()) IconAction(Glyph.CLOSE, "清空搜索") { query = "" } }, singleLine = true)
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !body, onClick = { body = false }, label = { Text("书目") })
            FilterChip(selected = body, onClick = { body = true }, label = { Text("离线正文") })
            AssistChip(onClick = { openWebsite(context, "https://www.marxists.org/chinese/search/index.html") },
                label = { Text("站内在线搜索") }, trailingIcon = { GlyphIcon(Glyph.LINK, size = 16.dp) })
        }
        LazyColumn(Modifier.weight(1f), state = scroll, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 5.dp)) {
            item("scope") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = author.isNotEmpty(), onClick = { filter = "author" },
                        label = { Text(author.ifBlank { "按作者" }, maxLines = 1) })
                    FilterChip(selected = collection.isNotEmpty(), onClick = { filter = "collection" },
                        label = { Text(collectionTitle.ifBlank { "按文集" }, maxLines = 1) })
                }
                Text(if (body) "全库已有 $indexedCount 篇离线正文索引" else "全库已收录 $catalogCount 条书目",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                !active -> item { MessagePanel("搜索中文文献", if (body) "搜索已下载的 HTML 正文，输入至少两个汉字" else "输入作品名、作者，或选择文集") }
                working -> item { LoadingPanel(if (body) "正在搜索离线正文" else "正在搜索文库目录") }
                failure -> item { MessagePanel("搜索暂时无法完成", "可修改关键词或搜索范围后重试") }
                body && paragraphs.isEmpty() -> item { MessagePanel("未找到正文结果", "可调整关键词或筛选范围") }
                !body && entries.isEmpty() -> item { MessagePanel("未找到书目", "可同步更多目录，或打开站内在线搜索") }
                body -> items(paragraphs.take(ResultsPerPage), key = { it.id }) { paragraph ->
                    val title = paragraph.title?.takeIf(String::isNotBlank) ?: paragraph.path.substringAfterLast('/')
                    EntryRow(title, paragraph.text.take(150), Glyph.FIND) {
                        open(DocumentRoute(paragraph.path, paragraph.anchor, title = title,
                            quote = paragraph.text.take(75), digest = paragraph.digest))
                    }
                }
                else -> items(entries.drop(page * ResultsPerPage).take(ResultsPerPage), key = { it.key }) { entry ->
                    EntryRow(entry.title, listOf(entry.author, entry.category).filter(String::isNotBlank).joinToString(" · ")) {
                        open(entry.route())
                    }
                }
            }
            if (active && !working && !failure && (page > 0 || next)) item("pages") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { page-- }, enabled = page > 0) { Text("上一页") }
                    Text("第 ${page + 1} 页")
                    TextButton(onClick = { page++ }, enabled = next) { Text("下一页") }
                }
            }
        }
    }
    if (filter.isNotEmpty()) SearchFilter(model, filter == "author", { filter = "" }) { path, title ->
        if (filter == "author") author = title else {
            collection = path
            collectionTitle = title
        }
        filter = ""
    }
}

@Composable
private fun SearchFilter(model: LibraryModel, byAuthor: Boolean, dismiss: () -> Unit, select: (String, String) -> Unit) {
    var query by rememberSaveable(byAuthor) { mutableStateOf("") }
    val authors by produceState(emptyList<String>(), model, byAuthor) {
        if (byAuthor) value = model.archive.catalogAuthors()
    }
    val collections by produceState(emptyList<CatalogEntry>(), model, byAuthor, query) {
        if (!byAuthor) {
            delay(120)
            value = model.archive.findCatalog(query, directoriesOnly = true).distinctBy { it.path }
        }
    }
    val keyword = model.app.chinese.fold(query)
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (byAuthor) "筛选作者" else "筛选文集和目录") },
        text = {
            Column {
                OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth(),
                    label = { Text(if (byAuthor) "作者名" else "文集或目录名") }, singleLine = true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    item { EntryRow(if (byAuthor) "全部作者" else "全部文集") { select("", "") } }
                    if (byAuthor) {
                        items(authors.filter { keyword in model.app.chinese.fold(it) }, key = { it }) { name ->
                            EntryRow(name) { select("", name) }
                        }
                    } else items(collections, key = { it.path }) { entry ->
                        EntryRow(entry.title, entry.author) { select(entry.path, entry.title) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}
