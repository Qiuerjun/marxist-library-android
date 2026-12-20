package app.marxistlibrary.reader.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import app.marxistlibrary.reader.ui.LibrarySheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.openWebsite
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.ui.EntryRow
import app.marxistlibrary.reader.ui.Glyph
import app.marxistlibrary.reader.ui.LoadingPanel
import app.marxistlibrary.reader.ui.MessagePanel
import app.marxistlibrary.reader.ui.SectionTitle
import app.marxistlibrary.reader.ui.Toolbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AttachmentScreen(
    model: LibraryModel, page: OpenPage, route: DocumentRoute, back: () -> Unit, download: () -> Unit,
    favorite: () -> Unit, saved: Boolean, openOriginal: () -> Unit, chooseSource: () -> Unit
) {
    val file = page.file
    if (file == null) {
        Column {
            Toolbar(page.title, back)
            MessagePanel("找不到附件", action = "打开原网页", onAction = openOriginal)
        }
        return
    }
    val context = LocalContext.current
    fun external() {
        if (!openAttachment(context, file, page.format)) model.notice("找不到可以打开此格式的应用")
    }
    if (page.format == PageFormat.PDF) PdfScreen(model, page, route, file, back, download, favorite, saved, ::external, openOriginal, chooseSource)
    else EpubScreen(model, page, route, file, back, download, favorite, saved, ::external, openOriginal, chooseSource)
}

@Composable
private fun EpubScreen(
    model: LibraryModel, page: OpenPage, route: DocumentRoute, file: File, back: () -> Unit, download: () -> Unit,
    favorite: () -> Unit, saved: Boolean, external: () -> Unit, openOriginal: () -> Unit, chooseSource: () -> Unit
) {
    val context = LocalContext.current
    val publication by produceState<Result<EpubBook>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { EpubBook.open(file) } }
    }
    val book = publication?.getOrNull()
    var index by rememberSaveable(file.path) { mutableIntStateOf(-1) }
    var wanted by rememberSaveable(file.path) { mutableStateOf("") }
    var quote by rememberSaveable(file.path) { mutableStateOf("") }
    var offset by rememberSaveable(file.path) { mutableIntStateOf(0) }
    var showSearch by rememberSaveable(file.path) { mutableStateOf(false) }
    var seek by rememberSaveable(file.path) { mutableIntStateOf(0) }
    LaunchedEffect(book, route) {
        if (book != null && index < 0) {
            val recent = model.library.mostRecent(route.edition)?.takeIf { it.path == route.path }
            wanted = route.anchor.ifBlank { recent?.anchor.orEmpty() }
            quote = route.quote.ifBlank { recent?.quote.orEmpty() }
            offset = if (route.anchor.isNotBlank()) route.offset else recent?.offset ?: 0
            index = chapterIndex(wanted, book.chapters.size)
        }
    }
    val section by key(book, index) {
        produceState<Result<EpubPage>?>(null) {
            if (book != null && index >= 0) value = withContext(Dispatchers.IO) { runCatching { book.page(index) } }
        }
    }
    val content = section?.getOrNull()
    if (book == null || content == null || index < 0) {
        Column(Modifier.fillMaxSize()) {
            Toolbar(route.title.ifBlank { page.title }, back)
            if (publication?.isFailure == true || section?.isFailure == true) {
                MessagePanel("暂时无法显示 EPUB", "可用系统阅读应用打开原件", "打开附件", external, "打开原网页", openOriginal)
            } else LoadingPanel("正在准备 EPUB")
        }
        return
    }
    val chapters = remember(book) {
        book.contents.mapIndexed { number, item ->
            val anchor = if (item.chapter == null) "epub-group:$number" else "epub:${item.chapter}:${item.anchor}"
            Chapter(ArchiveRef(page.ref.path, anchor), item.title, item.level, item.chapter != null)
        }.ifEmpty {
            book.chapters.mapIndexed { number, chapter -> Chapter(ArchiveRef(page.ref.path, "epub:$number:"), chapter.title) }
        }
    }
    val branch = "epub:$index:"
    fun change(target: Int, anchor: String = "") {
        if (target in book.chapters.indices) {
            quote = ""
            offset = 0
            wanted = "epub:$target:$anchor"
            index = target
            seek++
        }
    }
    key(index, wanted, seek) {
        TextReader(
            model, page, route.copy(anchor = wanted, quote = quote, offset = offset,
                title = "${page.title} · ${book.chapters[index].title}"),
            content.html, content.headings, branch, asset = { book.image(content, it) }, siblings = chapters,
            previous = if (index > 0) ({ change(index - 1) }) else null,
            next = if (index < book.chapters.lastIndex) ({ change(index + 1) }) else null,
            openChapter = { chapter ->
                val target = chapter.ref.anchor.removePrefix("epub:").substringAfter(':', "")
                change(chapterIndex(chapter.ref.anchor, book.chapters.size), target)
            },
            onLink = { uri ->
                if (uri.host == ReaderWeb.Host && uri.pathSegments.firstOrNull() == "epub") {
                    uri.lastPathSegment?.toIntOrNull()?.let { change(it, uri.fragment.orEmpty()) }
                } else if (uri.host != "epub.invalid") openWebsite(context, uri.toString())
            },
            back = back, download = download, favorite = favorite, saved = saved, openOriginal = openOriginal, chooseSource = chooseSource,
            searchBook = { showSearch = true }, showSectionContents = book.contents.isEmpty()
        )
    }
    if (showSearch) EpubSearchSheet(book, model.app.chinese::fold, { showSearch = false }) { match ->
        showSearch = false
        change(match.chapter, match.anchor)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EpubSearchSheet(
    book: EpubBook, normalize: (String) -> String, dismiss: () -> Unit, open: (EpubMatch) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val count = remember(book, query) { MutableStateFlow(0) }
    val scanned by count.collectAsStateWithLifecycle()
    var result by remember(book, query) { mutableStateOf<EpubSearchResult?>(null) }
    var failed by remember(book, query) { mutableStateOf(false) }
    val searchable = normalize(query).isNotBlank()
    LaunchedEffect(book, query) {
        if (!searchable) return@LaunchedEffect
        delay(220)
        try {
            result = book.search(query, normalize) { count.value = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    LibrarySheet(onDismissRequest = dismiss, expanded = true) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).imePadding().padding(horizontal = 20.dp)) {
            item {
                SectionTitle("全书查找")
                OutlinedTextField(query, { query = it.take(160) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("在此 EPUB 中搜索") })
            }
            val ready = result
            when {
                !searchable -> item { Text("查找这本书所有章节中的文字", Modifier.padding(vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                failed -> item { MessagePanel("暂时无法搜索这本书", "可返回章节继续阅读") }
                ready == null -> item {
                    LoadingPanel("正在搜索全书", "$scanned / ${book.chapters.size} 节",
                        scanned.toFloat() / book.chapters.size)
                }
                else -> {
                    item {
                        val details = listOfNotNull(
                            if (ready.matches.isEmpty()) "没有找到匹配" else "${ready.matches.size} 处匹配",
                            if (ready.skipped > 0) "${ready.skipped} 节无法读取" else null,
                            if (ready.limited) "已达到单次搜索上限" else null
                        )
                        Text(details.joinToString("，"), Modifier.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    items(ready.matches) { match ->
                        EntryRow(book.chapters[match.chapter].title, match.text, Glyph.FIND) { open(match) }
                    }
                }
            }
        }
    }
}

private fun chapterIndex(anchor: String, size: Int): Int =
    (anchor.removePrefix("epub:").substringBefore(':').toIntOrNull() ?: 0).coerceIn(0, (size - 1).coerceAtLeast(0))

private fun openAttachment(context: Context, file: File, format: PageFormat): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val type = if (format == PageFormat.PDF) "application/pdf" else "application/epub+zip"
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
