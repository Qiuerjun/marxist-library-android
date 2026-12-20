package app.marxistlibrary.reader.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import app.marxistlibrary.reader.catalog.PageFormat
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.CatalogEntry
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ParagraphMatch
import app.marxistlibrary.reader.openWebsite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

private const val ResultsPerPage = 60
private data class Passage(val match: ParagraphMatch, val excerpt: String)

// Keep the original paragraph for navigation. Only the visible snippet follows the match.
internal fun searchExcerpt(text: String, query: String): String {
    val term = query.trim()
    val index = if (term.isEmpty()) -1 else text.indexOf(term, ignoreCase = true)
    var start = (index - 6).coerceAtLeast(0)
    if (start > 0 && text[start].isLowSurrogate()) start--
    var end = minOf(start + 150, text.length)
    if (end < text.length && text[end].isLowSurrogate()) end--
    return (if (start == 0) "" else "…") + text.substring(start, end)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    model: LibraryModel, open: (DocumentRoute) -> Unit, settings: () -> Unit,
    initialCollection: String = "", initialTitle: String = "", back: (() -> Unit)? = null,
    editQuery: Boolean = false, initialQuery: String = "", onEditing: () -> Unit = {}
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var format by rememberSaveable { mutableStateOf<PageFormat?>(null) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var body by rememberSaveable { mutableStateOf(false) }
    var author by rememberSaveable { mutableStateOf("") }
    var collection by rememberSaveable(initialCollection) { mutableStateOf(initialCollection) }
    var collectionTitle by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var filter by rememberSaveable { mutableStateOf("") }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val revision = if (body) model.settings.indexVersion.collectAsStateWithLifecycle(initialValue = 0).value else 0
    val coverage = if (body) model.archive.indexedDocumentCount.collectAsStateWithLifecycle(initialValue = 0).value
        else model.catalogCount.collectAsStateWithLifecycle().value
    val kind = if (body) null else format
    fun submit() {
        focus.clearFocus()
        val text = query
        model.action { model.settings.rememberSearch(text) }
    }
    var page by rememberSaveable(query, body, author, collection, kind) { mutableIntStateOf(0) }
    val readerPage = page
    val needsTerm = remember(body, query) {
        body && query.isNotBlank() && model.app.chinese.run { matchQuery(fold(query)).isBlank() }
    }
    val active = if (body) query.isNotBlank() && !needsTerm
        else query.isNotBlank() || author.isNotEmpty() || collection.isNotEmpty() || kind != null
    var entries by remember { mutableStateOf(emptyList<CatalogEntry>()) }
    var paragraphs by remember { mutableStateOf(emptyList<Passage>()) }
    var working by remember(query, body, author, collection, kind, coverage, revision, readerPage) { mutableStateOf(active) }
    var failure by remember(query, body, author, collection, kind, coverage, revision, readerPage) { mutableStateOf(false) }
    // A short loading list would clamp the restored result position before Room returns.
    val scroll = rememberSaveable(query, body, author, collection, kind, page, saver = LazyListState.Saver) { LazyListState() }
    val loadingScroll = remember(query, body, author, collection, page) { LazyListState() }
    LaunchedEffect(query, body, author, collection, kind, coverage, revision, readerPage) {
        failure = false
        if (active) {
            working = true
            try {
                if (readerPage == 0 && query.isNotBlank()) delay(160)
                if (body) {
                    val term = query
                    val matches = model.archive.findParagraphs(term, author, collection, ResultsPerPage + 1, readerPage * ResultsPerPage)
                    paragraphs = withContext(Dispatchers.Default) {
                        matches.map { Passage(it, searchExcerpt(it.text, term)) }
                    }
                    if (paragraphs.isEmpty() && readerPage > 0) page = 0
                } else {
                    entries = model.archive.findCatalog(query, author, collection, format = kind,
                        limit = ResultsPerPage + 1, offset = readerPage * ResultsPerPage)
                    if (entries.isEmpty() && readerPage > 0) page = 0
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            } finally {
                working = false
            }
        }
    }
    val applied = listOfNotNull(author.ifBlank { null }, collectionTitle.ifBlank { null }, kind?.label)
    val next = (if (body) paragraphs.size else entries.size) > ResultsPerPage
    // Only the home search field requests input. Swiping to Search preserves the result position.
    val input = remember { FocusRequester() }
    LaunchedEffect(editQuery, working) {
        if (editQuery && !working) scroll.scrollToItem(0)
    }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val suggestions = !active && !body
    val recent = if (suggestions) model.recent.collectAsStateWithLifecycle().value.orEmpty() else emptyList()
    val featured = remember(model) {
        model.archive.seedEntries().asSequence().filter { it.category == "推荐" }.take(4).toList()
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).swipeBack(back != null)) {
        // Leave room for the first match above the keyboard. Keep the directory's back button.
        if (typing && back == null) Spacer(Modifier.statusBarsPadding())
        else Toolbar("搜索", back) { IconAction(Glyph.SETTINGS, "设置", action = settings) }
        LazyColumn(Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 720.dp).reveal(body to page, if (body) 1 else -1), state = if (working) loadingScroll else scroll,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item("query") {
                if (editQuery && !working) LaunchedEffect(input) {
                    input.requestFocus()
                    onEditing()
                }
                OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth().horizontalControl().focusRequester(input),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = Color.Transparent),
                    shape = RoundedCornerShape(28.dp), placeholder = {
                        Text(if (density.fontScale > 1.15f) "搜索关键词" else "作者、作品或关键词",
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = { GlyphIcon(Glyph.FIND, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (query.isNotBlank()) IconAction(Glyph.CLOSE, "清空搜索") { query = "" }
                            TextButton(onClick = { focus.clearFocus(); showFilters = true }) {
                                Text(if (applied.isEmpty()) "筛选" else "筛选 ${applied.size}")
                            }
                        }
                    }, singleLine = true)
                Spacer(Modifier.height(6.dp))
                LibraryTabs(listOf("书目", "离线正文", "在线 ↗"), if (body) "离线正文" else "书目") { tab ->
                    if (tab == "在线 ↗") {
                        if (!openWebsite(context, "https://www.marxists.org/chinese/search/index.html")) {
                            model.notice("找不到可打开链接的浏览器")
                        }
                    } else body = tab == "离线正文"
                }
            }
            item("scope") {
                if (applied.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (author.isNotEmpty()) AssistChip({ author = "" }, { Text("$author ×") })
                    if (collection.isNotEmpty()) AssistChip({ collection = ""; collectionTitle = "" }, { Text("$collectionTitle ×") })
                    if (kind != null) AssistChip({ format = null }, { Text("${kind.label} ×") })
                }
                if (!typing) Text(if (body) "全库已有 $coverage 篇离线正文索引" else "全库已收录 $coverage 条书目", Modifier.padding(vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                needsTerm -> item { MessagePanel("请输入至少两个连续汉字或一个完整单词", "单个汉字可在阅读器内查找") }
                !active && body -> item { MessagePanel("搜索离线正文", "输入至少两个连续汉字或一个完整单词") }
                !active -> {
                    // Keep suggestions in separate lazy rows. Resolving books below the
                    // fold can otherwise delay the first frame of a swipe into Search.
                    item("history") { SearchHistory(model) { query = it } }
                    item("authors") { SuggestedAuthors(model) { query = it } }
                    if (recent.isNotEmpty()) {
                        item("recent") { SectionTitle("最近阅读") }
                        items(recent.take(3), key = { "recent-" + it.edition }) { position ->
                            val info = rememberResumeInfo(model, position)
                            EntryRow(info.title, info.detail, Glyph.CLOCK) { open(DocumentRoute.from(position)) }
                        }
                    } else {
                        item("featured") { SectionTitle("经典文献") }
                        items(featured, key = { "featured-" + it.key }) { entry ->
                            EntryRow(entry.title, entry.author) { open(entry.route()) }
                        }
                    }
                }
                working -> item {
                    LoadingPanel(if (body) "正在搜索离线正文" else "正在搜索文库目录")
                    repeat(3) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Spacer(Modifier.fillMaxWidth(.68f).height(18.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
                            Spacer(Modifier.width(108.dp).height(12.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
                        }
                    }
                }
                failure -> item { MessagePanel("搜索暂时无法完成", "可修改关键词或搜索范围后重试") }
                body && paragraphs.isEmpty() -> item { MessagePanel("未找到正文结果", "可调整关键词或筛选范围") }
                !body && entries.isEmpty() -> item { MessagePanel("未找到书目", "可同步更多目录，或打开站内在线搜索") }
                body -> items(paragraphs.take(ResultsPerPage), key = { it.match.id }) { (paragraph, excerpt) ->
                    val title = paragraph.title?.takeIf(String::isNotBlank) ?: paragraph.path.substringAfterLast('/')
                    EntryRow(title, excerpt, Glyph.FIND, query = query) {
                        submit()
                        open(DocumentRoute(paragraph.path, paragraph.anchor, title = title,
                            quote = paragraph.text.take(75), digest = paragraph.digest))
                    }
                }
                else -> items(entries.take(ResultsPerPage), key = { it.key }) { entry ->
                    val byline = entry.author.takeUnless { it == entry.title }.orEmpty()
                    val detail = listOf(byline, entry.category).filter(String::isNotBlank).distinct().joinToString("　")
                    EntryRow(entry.title, detail, query = query) {
                        submit()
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
    var generation by remember { mutableIntStateOf(0) }
    if (showFilters) key(generation) {
        LibrarySheet(onDismissRequest = {
            if (filter.isEmpty()) showFilters = false else {
                filter = ""
                generation++
            }
        }, expanded = true, onNavigateUp = if (filter.isEmpty()) null else ({ filter = "" })) { close ->
            PanelPages(filter) { shown ->
                if (shown.isNotEmpty()) {
                    val byAuthor = shown == "author"
                    SearchFilter(model, byAuthor, if (byAuthor) author else collection, { filter = "" }) { path, title ->
                        if (byAuthor) author = title else {
                            collection = path
                            collectionTitle = title
                        }
                        filter = ""
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                        SectionTitle("筛选范围", "重置") {
                            author = ""
                            collection = ""
                            collectionTitle = ""
                            format = null
                        }
                        EntryRow("按作者", author.ifBlank { "全部作者" }, Glyph.FIND) { filter = "author" }
                        EntryRow("按文集", collectionTitle.ifBlank { "全部文集" }, Glyph.SHELF) { filter = "collection" }
                        if (!body) {
                            SectionTitle("文献类型")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PageFormat.entries.forEach { type ->
                                    FilterChip(format == type, { format = if (format == type) null else type }, { Text(type.label) })
                                }
                            }
                        }
                        androidx.compose.material3.Button(close, Modifier.fillMaxWidth()) { Text("查看结果") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHistory(model: LibraryModel, search: (String) -> Unit) {
    val history by model.settings.searchHistory.collectAsStateWithLifecycle(initialValue = false to emptyList())
    if (history.first && history.second.isNotEmpty()) {
        SectionTitle("最近搜索", "清空") { model.action { model.settings.clearSearches() } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            history.second.forEach { term ->
                AssistChip(onClick = { search(term) }, label = { Text(term.take(18)) })
            }
        }
    }
}

@Composable
private fun SuggestedAuthors(model: LibraryModel, search: (String) -> Unit) {
    val authors = remember(model) {
        model.archive.seedEntries().asSequence().filter { it.category == "作者" }.take(6).toList()
    }
    SectionTitle("常用作者")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val nameWidth = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.fontSize.toDp() * 6 }
        val columns = if (maxWidth >= (nameWidth + 46.dp) * 3) 3 else if (maxWidth >= (nameWidth + 46.dp) * 2) 2 else 1
        Column {
            authors.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { entry ->
                        Surface(onClick = { search(entry.title) }, modifier = Modifier.weight(1f),
                            color = Color.Transparent, shape = RoundedCornerShape(8.dp)) {
                            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AuthorMedallion(entry.path, entry.title, 28.dp)
                                Text(entry.title, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun SearchFilter(model: LibraryModel, byAuthor: Boolean, selected: String, dismiss: () -> Unit, select: (String, String) -> Unit) {
    var query by rememberSaveable(byAuthor) { mutableStateOf("") }
    var ready by remember(byAuthor, query) { mutableStateOf(false) }
    val authors by produceState<List<String>?>(null, model, byAuthor) {
        if (byAuthor) value = model.archive.catalogAuthors()
    }
    var collectionPage by rememberSaveable(query) { mutableIntStateOf(0) }
    val collections by produceState(emptyList<CatalogEntry>(), model, byAuthor, query, collectionPage) {
        value = emptyList()
        if (!byAuthor) {
            if (collectionPage == 0) delay(120)
            value = model.archive.findDirectories(query, limit = ResultsPerPage + 1,
                offset = collectionPage * ResultsPerPage)
            ready = true
        }
    }
    val names by produceState(emptyList<String>(), authors, query) {
        val data = authors ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val keyword = model.app.chinese.fold(query)
            if (keyword.isBlank()) data else data.filter { keyword in model.app.chinese.fold(it) }
        }
        ready = true
    }
    Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp)) {
        PublicationHeader(if (byAuthor) "筛选作者" else "筛选文集和目录", dismiss)
        // Keep the search field and back button stationary when results disappear or refill.
        // The sheet still constrains this height in landscape and above the keyboard.
        LazyColumn(Modifier.fillMaxWidth().height(520.dp),
            contentPadding = PaddingValues(bottom = 18.dp), state = remember(query, collectionPage) { LazyListState() }) {
            item {
                OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth(),
                    label = { Text(if (byAuthor) "作者名" else "文集或目录名") }, singleLine = true,
                    trailingIcon = { if (query.isNotEmpty()) IconAction(Glyph.CLOSE, "清空筛选词") { query = "" } })
            }
            item { EntryRow(if (byAuthor) "全部作者" else "全部文集", current = selected.isEmpty()) { select("", "") } }
            if (ready && query.isNotBlank() && (if (byAuthor) names.isEmpty() else collections.isEmpty())) {
                item { MessagePanel(if (byAuthor) "没有匹配的作者" else "没有匹配的文集或目录", "请换一个关键词试试") }
            }
            if (byAuthor) {
                items(names, key = { it }) { name -> EntryRow(name, current = name == selected, query = query) { select("", name) } }
            } else {
                items(collections.take(ResultsPerPage), key = { it.path }) { entry ->
                    EntryRow(entry.title, entry.author, current = entry.path == selected, query = query) { select(entry.path, entry.title) }
                }
                if (collectionPage > 0 || collections.size > ResultsPerPage) item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ collectionPage-- }, enabled = collectionPage > 0) { Text("上一页") }
                        TextButton({ collectionPage++ }, enabled = collections.size > ResultsPerPage) { Text("下一页") }
                    }
                }
            }
        }
    }
}
