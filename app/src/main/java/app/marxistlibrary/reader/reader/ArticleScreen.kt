package app.marxistlibrary.reader.reader

import android.net.Uri
import android.app.Activity
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.toColorInt
import app.marxistlibrary.reader.ui.ReadingSlider
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.Role
import app.marxistlibrary.reader.ui.GlyphIcon
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.FlowRow
import app.marxistlibrary.reader.ui.PublicationHeader
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.LocalIndication
import app.marxistlibrary.reader.ui.LibrarySheet
import app.marxistlibrary.reader.ui.pressScale
import app.marxistlibrary.reader.ui.PanelPages
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.htmlEncode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.ArchiveMarkup
import app.marxistlibrary.reader.catalog.Heading
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.openWebsite
import app.marxistlibrary.reader.shareText
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.excerpt.*
import app.marxistlibrary.reader.Bookmark
import app.marxistlibrary.reader.ui.AppearanceOptions
import app.marxistlibrary.reader.ui.EntryRow
import app.marxistlibrary.reader.ui.Glyph
import app.marxistlibrary.reader.ui.IconAction
import app.marxistlibrary.reader.ui.LoadingPanel
import app.marxistlibrary.reader.ui.MessagePanel
import app.marxistlibrary.reader.ui.LocalReaderColors
import app.marxistlibrary.reader.ui.NoteDialog
import app.marxistlibrary.reader.ui.SectionTitle
import app.marxistlibrary.reader.ui.SliderSetting
import app.marxistlibrary.reader.ui.Toolbar
import app.marxistlibrary.reader.ui.TypographyOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun ReaderTool(modifier: Modifier, glyph: Glyph, label: String, enabled: Boolean = true, action: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    val source = remember { MutableInteractionSource() }
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    val button = modifier.pressScale(source, .91f).clip(RoundedCornerShape(20.dp))
        .clickable(interactionSource = source, indication = LocalIndication.current,
        enabled = enabled, role = Role.Button, onClick = action)
        .heightIn(min = 48.dp).padding(vertical = 4.dp)
    if (compact) Row(button, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
        GlyphIcon(glyph, size = 20.dp, color = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    } else Column(button, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        GlyphIcon(glyph, size = 20.dp, color = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
fun ArticleScreen(
    model: LibraryModel, page: OpenPage, route: DocumentRoute, siblings: List<Chapter>,
    back: () -> Unit, replace: (Chapter) -> Unit, openLink: suspend (ArchiveRef) -> Unit, download: () -> Unit,
    favorite: () -> Unit, saved: Boolean, openOriginal: () -> Unit, chooseSource: () -> Unit, retry: () -> Unit
) {
    val context = LocalContext.current
    val html by key(page.ref.path, page.digest) {
        produceState<Result<String>?>(null) {
            value = withContext(Dispatchers.IO) {
                val name = page.title.htmlEncode()
                val address = page.ref.original.htmlEncode()
                val attribution = page.details.attribution.htmlEncode()
                val rights = page.details.rights.htmlEncode()
                val source = try {
                    page.file?.readText() ?: throw java.io.IOException("正文文件缺失")
                } catch (failure: java.io.IOException) {
                    return@withContext Result.failure(failure)
                }
                val body = if (source.contains("<br", ignoreCase = true)) ArchiveMarkup.readingBody(source).html() else source
                Result.success(body + """<div class="source-credit"><p>来源 <a href="$address">Marxists Internet Archive</a></p><p>$name $attribution $rights</p></div>""")
            }
        }
    }
    val illustrations = remember(page.digest) { page.details.illustrations.associateBy { "${it.key}.${it.extension}" } }
    var recoveredImages by remember(page.digest) { mutableStateOf(false) }
    LaunchedEffect(page.digest) { recoveredImages = model.archive.warmIllustrations(page) }
    val content = html?.getOrNull()
    if (content == null) {
        Column {
            Toolbar(route.title.ifBlank { page.title }, back)
            if (html?.isFailure == true) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MessagePanel("无法读取本地正文", "请检查存储空间或重新获取文献。", "重新获取", retry,
                        "打开原网页", openOriginal)
                }
            } else LoadingPanel("正在排版正文")
        }
        return
    }
    TextReader(
        model, page, route, content, page.details.headings, "",
        asset = { name ->
            illustrations[name]?.let { image ->
                val file = model.archive.files.image(image.key, image.extension)
                if (file.isFile) {
                    val type = if (image.extension in setOf("jpg", "jpeg")) "jpeg" else image.extension
                    runCatching { ReaderAsset("image/$type", file.inputStream()) }.getOrNull()
                } else null
            }
        },
        reloadImages = recoveredImages,
        siblings = siblings, openChapter = replace,
        onLink = { uri ->
            model.action {
                val ref = model.mirrors.fromSharedText(uri.toString())
                if (ref == null || ArchiveMarkup.externalFormat(ref.path) != null) openWebsite(context, uri.toString())
                else openLink(ref)
            }
        },
        back = back, download = download, favorite = favorite, saved = saved, openOriginal = openOriginal,
        chooseSource = chooseSource
    )
}

private val textAnchorSaver = listSaver<TextAnchor?, Any>(
    save = { anchor -> anchor?.let { listOf(it.id, it.quote, it.offset) }.orEmpty() },
    restore = { TextAnchor(it[0] as String, it[1] as String, it[2] as Int) }
)

private val selectionSaver = listSaver<ReaderSelection?, Any>(
    save = { item -> item?.let { listOf(it.anchor.id, it.anchor.quote, it.anchor.offset, it.text) }.orEmpty() },
    restore = { ReaderSelection(TextAnchor(it[0] as String, it[1] as String, it[2] as Int), it[3] as String) }
)

// The same text reader presents safe archive HTML and EPUB chapters.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextReader(
    model: LibraryModel, page: OpenPage, route: DocumentRoute, html: String, headings: List<Heading>,
    anchorPrefix: String, asset: (String) -> ReaderAsset?, reloadImages: Boolean = false,
    siblings: List<Chapter> = emptyList(), previous: (() -> Unit)? = null, next: (() -> Unit)? = null,
    openChapter: (Chapter) -> Unit = {}, onLink: (Uri) -> Unit,
    back: () -> Unit, download: () -> Unit, favorite: () -> Unit, saved: Boolean, openOriginal: () -> Unit,
    chooseSource: () -> Unit, searchBook: (() -> Unit)? = null, showSectionContents: Boolean = true
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val colors = LocalReaderColors.current
    val fontScale = LocalDensity.current.fontScale
    val currentSettings by rememberUpdatedState(preferences)
    val currentColors by rememberUpdatedState(colors)
    val currentLink by rememberUpdatedState(onLink)
    val contents = headings
    val marks by remember(model, route.path) { model.library.marks(route.path) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val localMarks = remember(marks, anchorPrefix) {
        marks.filter { it.anchor.startsWith(anchorPrefix) }.map { it.copy(anchor = it.anchor.removePrefix(anchorPrefix)) }
    }
    var initial by remember(route, page.digest, anchorPrefix) { mutableStateOf<TextAnchor?>(null) }
    var lastAnchor by rememberSaveable(route, anchorPrefix, stateSaver = textAnchorSaver) {
        mutableStateOf<TextAnchor?>(null)
    }
    LaunchedEffect(route, page.digest, anchorPrefix) {
        // A search result or contents link picks where to enter the first time.
        initial = lastAnchor ?: if (route.anchor.isNotBlank() || route.quote.isNotBlank()) {
            TextAnchor(route.anchor.removePrefix(anchorPrefix), route.quote, route.offset)
        } else {
            model.library.mostRecent(route.edition)
                ?.takeIf { it.path == route.path && it.anchor.startsWith(anchorPrefix) }
                ?.let { TextAnchor(it.anchor.removePrefix(anchorPrefix), it.quote, it.offset) } ?: TextAnchor()
        }
    }
    var browser by remember(route, page.digest, anchorPrefix) { mutableStateOf<ReaderWeb?>(null) }
    var toolbarRect by remember(browser) { mutableStateOf<android.graphics.Rect?>(null) }
    var extended by remember(browser) { mutableStateOf<Pair<String, ReaderSelection>?>(null) }
    var selectedMark by remember(browser) { mutableStateOf<Bookmark?>(null) }
    var editMark by remember(browser) { mutableStateOf<Bookmark?>(null) }
    var paragraphs by remember(browser) { mutableStateOf(false) }
    var pendingSpeech by remember(browser) { mutableStateOf<ReaderSelection?>(null) }
    var rendererFailed by remember(route, page.digest, anchorPrefix) { mutableStateOf(false) }
    val readingScope = rememberCoroutineScope()
    var sheet by rememberSaveable { mutableStateOf("") }
    var immersive by rememberSaveable { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    var marked by remember(route) { mutableStateOf(false) }
    LaunchedEffect(marked) {
        if (marked) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            delay(900)
            marked = false
        }
    }
    DisposableEffect(immersive, context) {
        val window = (context as? Activity)?.window
        val bars = if (immersive && window != null) WindowCompat.getInsetsController(window, window.decorView) else null
        val previousBehavior = bars?.systemBarsBehavior
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars?.show(WindowInsetsCompat.Type.systemBars())
            if (previousBehavior != null) bars.systemBarsBehavior = previousBehavior
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var match by remember { mutableStateOf(0 to 0) }
    var note by rememberSaveable(route, page.digest, anchorPrefix, stateSaver = selectionSaver) {
        mutableStateOf<ReaderSelection?>(null)
    }
    var footnote by remember(route, page.digest, anchorPrefix) { mutableStateOf<ReaderFootnote?>(null) }
    var location by remember(route, page.digest, anchorPrefix) { mutableStateOf<ReaderLocation?>(null) }
    var leaving by remember(route, page.digest, anchorPrefix) { mutableStateOf(false) }
    var returning by remember(route, page.digest, anchorPrefix) { mutableStateOf(false) }
    var speaker by remember(route, page.digest, anchorPrefix) { mutableStateOf<Speech?>(null) }
    // WebView reports a new character offset while scrolling. Only the section and
    // visible progress belong to the UI. The exact anchor is saved independently.
    val section by remember(route, page.digest, anchorPrefix) { derivedStateOf { location?.section } }
    val activeSection = remember(contents, section) { contents.indexOfFirst { it.id == section } }
    val sharedSections = remember(siblings, route.path, anchorPrefix) {
        if (anchorPrefix.isNotEmpty()) emptyList() else siblings.filter { it.ref.path == route.path }
            .takeIf { it.size > 1 }.orEmpty().map { it.ref.anchor }.filter(String::isNotBlank)
    }
    LaunchedEffect(browser, sharedSections) {
        if (sharedSections.isNotEmpty()) browser?.chapters(sharedSections)
    }
    val chapterStart by remember(route, page.digest, anchorPrefix) { derivedStateOf { location?.chapter } }
    val activeChapter = remember(siblings, route, anchorPrefix, section, chapterStart) {
        if (anchorPrefix.isEmpty()) {
            val anchor = chapterStart ?: route.anchor
            siblings.indexOfFirst { it.ref.path == route.path && it.ref.anchor == anchor }.takeIf { it >= 0 }
                ?: siblings.indexOfFirst { it.ref.path == route.path && it.title == route.title }.takeIf { it >= 0 }
                ?: siblings.indexOfFirst { it.ref.path == route.path }
        } else {
            val exact = anchorPrefix + section.orEmpty()
            siblings.indexOfFirst { it.ref.anchor == exact }.takeIf { it >= 0 }
                ?: siblings.indexOfFirst { it.ref.anchor.startsWith(anchorPrefix) }
        }
    }
    val title by rememberUpdatedState(
        siblings.getOrNull(activeChapter)?.title?.takeIf { sharedSections.isNotEmpty() && it.isNotBlank() }
            ?: route.title.ifBlank { page.title }
    )
    val previousAction = previous ?: if (anchorPrefix.isEmpty()) siblings.getOrNull(activeChapter - 1)?.let {
        { openChapter(it) }
    } else null
    val nextAction = next ?: if (anchorPrefix.isEmpty() && activeChapter >= 0) siblings.getOrNull(activeChapter + 1)?.let {
        { openChapter(it) }
    } else null
    val visibleHeadings = if (showSectionContents) contents else emptyList()
    val visibleSection = if (showSectionContents) activeSection else -1
    val currentLabel = contents.getOrNull(activeSection)?.title ?: siblings.getOrNull(activeChapter)?.title
        ?: if (contents.isEmpty()) "正文" else "正文开头"

    fun record(anchor: TextAnchor, at: Long = System.currentTimeMillis(), progress: Int? = location?.progress) =
        ReadingPosition(route.edition, route.path, title, page.digest, anchorPrefix + anchor.id, anchor.quote, anchor.offset, at, progress)

    fun mark(selection: ReaderSelection?, withNote: Boolean) {
        if (selection == null) model.notice("先长按选取正文")
        else if (selection.text.length > 10_000) model.notice("高亮与笔记限 10000 个字符，请缩短选文")
        else if (withNote) note = selection
        else model.action {
            model.library.addMark(record(selection.anchor), selection.text)
            model.notice("已添加高亮")
        }
    }

    fun speechPanel(selected: ReaderSelection? = null) {
        if (speaker == null) speaker = Speech(context, { browser?.showSpeech(it) }) { cursor, deliver ->
            browser?.spoken(cursor, deliver) ?: deliver(null)
        }
        if (selected != null) speaker?.stop()
        pendingSpeech = selected
        sheet = "speech"
    }

    fun action(label: String, selection: ReaderSelection) {
        val words = selection.text
        val position = record(selection.anchor)
        when (label) {
            "复制" -> { copyWords(context, words); model.notice("已复制") }
            "高亮" -> mark(selection, false)
            "笔记" -> mark(selection, true)
            "书摘" -> model.makeExcerpt(position, words, page)
            "复制引文" -> model.action {
                copyWords(context, model.quote(position, words, page).citation(Credit.FULL))
                model.notice("引文已复制")
            }
            "分享文字", "分享原文链接" -> model.action {
                shareText(context, if (label == "分享文字") words else page.ref.original, label)
            }
            "朗读选段" -> speechPanel(selection)
            "从这里朗读" -> if (selection.cursor == null) model.notice("无法定位选文，请选择正文段落") else speechPanel(selection)
            "篇内查找" -> if (words.length > 256) model.notice("请选取更短的词句") else {
                immersive = false
                query = words
                searching = true
            }
            "全库搜索" -> if (words.length <= 100) model.lookupText.trySend(words) else model.notice("请选取 100 字以内的关键词")
        }
    }

    fun capture(nextAction: () -> Unit) {
        if (leaving) return
        val web = browser
        if (web == null) {
            nextAction()
            return
        }
        leaving = true
        val at = System.currentTimeMillis()
        web.readLocation { current ->
            val savedAnchor = current?.anchor ?: lastAnchor
            readingScope.launch {
                try {
                    savedAnchor?.let {
                        lastAnchor = it
                        model.library.save(record(it, at, current?.progress ?: location?.progress))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    model.notice("暂时无法保存阅读位置")
                } finally {
                    leaving = false
                    if (isActive) nextAction()
                }
            }
        }
    }

    fun returnToLibrary() = capture {
        returning = true
        browser?.pauseForExit()
        back()
    }

    fun jump(heading: Heading) {
        val web = browser ?: return
        web.go(TextAnchor(heading.id)) { found ->
            if (found) sheet = "" else model.notice("找不到此目录项对应的正文位置")
        }
    }
    BackHandler {
        when {
            toolbarRect != null -> browser?.finishSelection()
            immersive -> immersive = false
            location?.atFootnote == true -> browser?.returnFromFootnote()
            searching -> searching = false
            else -> returnToLibrary()
        }
    }
    val currentCapture by rememberUpdatedState(browser)
    DisposableEffect(lifecycle, route, page.digest, anchorPrefix) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && returning) {
                currentCapture?.resumeAfterExit()
                returning = false
            }
            if (event == Lifecycle.Event.ON_PAUSE) {
                speaker?.pause()
                // Navigation may resize the outgoing WebView after we saved its last visible line.
                if (returning || leaving) return@LifecycleEventObserver
                val at = System.currentTimeMillis()
                currentCapture?.readLocation { current ->
                    (current?.anchor ?: lastAnchor)?.let {
                        lastAnchor = it
                        model.action { model.library.save(record(it, at, current?.progress ?: location?.progress)) }
                    }
                }
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            speaker?.close()
        }
    }
    LaunchedEffect(browser, colors, preferences, fontScale) { browser?.appearance(colors, preferences, fontScale) }
    LaunchedEffect(browser, localMarks) { browser?.updateMarks(localMarks) }
    LaunchedEffect(browser, reloadImages) { if (reloadImages) browser?.retryImages() }
    LaunchedEffect(route, page.digest, anchorPrefix, returning) {
        if (!returning) snapshotFlow { location }.collectLatest { place ->
            if (place == null) return@collectLatest
            val position = record(place.anchor, progress = place.progress)
            delay(450)
            model.library.save(position)
        }
    }
    LaunchedEffect(speaker, preferences.speechRate) { speaker?.rate(preferences.speechRate) }
    LaunchedEffect(browser, query, searching) {
        if (!searching || query.isBlank()) {
            match = 0 to 0
            browser?.clearMatches()
        } else {
            delay(130)
            browser?.findAllAsync(query)
        }
    }

    val motion = preferences.motion
    val enterMs = motion.duration(200)
    val exitMs = motion.duration(165)
    val paper = Color(colors.paper.toColorInt())
    val ink = Color(colors.ink.toColorInt())
    Column(Modifier.fillMaxSize().background(if (immersive) paper else MaterialTheme.colorScheme.surface)
        .then(if (immersive) Modifier.displayCutoutPadding() else Modifier.statusBarsPadding())) {
        AnimatedVisibility(!immersive, modifier = Modifier.zIndex(1f),
            enter = fadeIn(tween(enterMs)) + slideInVertically(tween(enterMs)) { if (motion.moves) -it / 2 else 0 },
            exit = fadeOut(tween(exitMs)) + slideOutVertically(tween(exitMs)) { if (motion.moves) -it / 2 else 0 }) {
            Toolbar(title, back = { if (searching) searching = false else returnToLibrary() }) {
                val scale by animateFloatAsState(if (marked && motion.moves) 1.18f else 1f, tween(motion.duration(200)))
                val markPress = remember { MutableInteractionSource() }
                IconButton(onClick = {
                    browser?.capture { anchor ->
                        if (anchor != null) model.action {
                            model.library.addMark(record(anchor))
                            marked = true
                            model.notice("已添加书签")
                        }
                    }
                }, interactionSource = markPress, modifier = Modifier.pressScale(markPress, .91f).scale(scale)) {
                    GlyphIcon(if (marked) Glyph.SAVED else Glyph.MARK, "添加书签",
                        color = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                IconAction(Glyph.MORE, "阅读操作") { sheet = "more" }
            }
        }
        if (searching) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it.take(160) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("篇内查找") }, supportingText = { if (query.isNotBlank()) Text("${match.first} / ${match.second}") })
                IconAction(Glyph.BACK, "上一个匹配", match.second > 0) { browser?.findNext(false) }
                IconAction(Glyph.NEXT, "下一个匹配", match.second > 0) { browser?.findNext(true) }
                IconAction(Glyph.CLOSE, "关闭查找") { searching = false }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 840.dp
            val start = initial
            if (rendererFailed) {
                MessagePanel("系统已释放正文渲染窗口", "可以从最近的阅读位置重新打开",
                    "重新打开", { rendererFailed = false })
            } else if (start == null) LoadingPanel("正在恢复阅读位置")
            else Row(Modifier.fillMaxSize()) {
                if (!immersive && wide && (contents.isNotEmpty() || siblings.isNotEmpty())) {
                    Surface(Modifier.width(265.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        ReaderContents(visibleHeadings, siblings, visibleSection, activeChapter, PaddingValues(13.dp),
                            ::jump) { capture { openChapter(it) } }
                    }
                }
                key(route, page.digest, anchorPrefix) {
                    AndroidView(
                        factory = { ctx ->
                            ReaderWeb(ctx, title, html, asset, currentColors, currentSettings, fontScale,
                                onLink = { uri -> capture { currentLink(uri) } },
                                onPosition = {
                                    location = it
                                    lastAnchor = it.anchor
                                },
                                onFootnote = { footnote = it },
                                onSelection = ::mark,
                                onReady = { opened ->
                                    opened.appearance(currentColors, currentSettings, fontScale, keepPosition = false)
                                    opened.contents(contents.map { it.id })
                                    opened.go(start) { ok ->
                                        if (!ok && (start.id.isNotBlank() || start.quote.isNotBlank())) {
                                            model.notice("找不到原定位，已打开正文开头")
                                        }
                                    }
                                    browser = opened
                                },
                                onRendererGone = {
                                    browser = null
                                    initial = location?.anchor ?: initial
                                    footnote = null
                                    location = location?.copy(atFootnote = false)
                                    match = 0 to 0
                                    speaker?.pause()
                                    if (sheet == "contents") sheet = ""
                                    rendererFailed = true
                                },
                                onFind = { index, count -> match = index to count },
                                onToggleTools = { hideOnly ->
                                    if (!searching && !leaving && sheet.isEmpty() && footnote == null) {
                                        immersive = hideOnly || !immersive
                                    }
                                }
                            )
                        },
                        modifier = Modifier.weight(1f).fillMaxSize().background(paper).clipToBounds()
                            .onGloballyPositioned { coordinates ->
                                browser?.alignReadingLine(
                                    coordinates.positionInRoot().y.roundToInt(), coordinates.size.width,
                                    immersive, enabled = !wide && !preferences.paged && !searching
                                )
                            },
                        update = { web ->
                            web.useLibraryMenu = preferences.librarySelection
                            web.onProblem = model::notice
                            web.onExcerpt = { action("书摘", it) }
                            web.onExpanded = { unit, result -> extended = unit to result }
                            web.onMarked = { selectedMark = it }
                            web.onToolbar = { if (browser === web) toolbarRect = it }
                        },
                        onRelease = { web ->
                            if (browser === web) browser = null
                            web.close()
                        }
                    )
                }
            }
        }
        val progress by remember(route, page.digest, anchorPrefix) { derivedStateOf { location?.progress } }
        val atFootnote by remember(route, page.digest, anchorPrefix) { derivedStateOf { location?.atFootnote == true } }
        if (immersive && preferences.showStatus) {
            val status by produceState("", context) {
                val clock = DateFormat.getTimeFormat(context)
                val battery = context.getSystemService(BatteryManager::class.java)
                while (isActive) {
                    val charge = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    value = clock.format(java.util.Date()) + (charge?.takeIf { it in 0..100 }?.let { "    电量 $it%" } ?: "")
                    delay(30_000)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .74f))
                progress?.let { Text("$it%", style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .74f)) }
            }
        }
        if (atFootnote) {
            TextButton(onClick = { browser?.returnFromFootnote() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("返回注号")
            }
        }
        AnimatedVisibility(!immersive,
            enter = fadeIn(tween(enterMs)) + slideInVertically(tween(enterMs)) { if (motion.moves) it / 2 else 0 },
            exit = fadeOut(tween(exitMs)) + slideOutVertically(tween(exitMs)) { if (motion.moves) it / 2 else 0 }) {
            Column {
                val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
                if (!compact) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(currentLabel, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    progress?.let {
                        LinearProgressIndicator(progress = { it / 100f },
                            modifier = Modifier.fillMaxWidth(.32f).height(3.dp),
                            trackColor = MaterialTheme.colorScheme.outlineVariant, gapSize = 0.dp, drawStopIndicator = {})
                        Text("$it%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                } else progress?.let {
                    LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp),
                        trackColor = MaterialTheme.colorScheme.outlineVariant, gapSize = 0.dp, drawStopIndicator = {})
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ReaderTool(Modifier.weight(1f), Glyph.TOC, "目录", browser != null) { sheet = "contents" }
                    ReaderTool(Modifier.weight(1f), Glyph.TYPE, "排版") { sheet = "appearance" }
                    ReaderTool(Modifier.weight(1f), Glyph.THEME, "主题") { sheet = "theme" }
                    ReaderTool(Modifier.weight(1f), Glyph.SPEAK, if (speaker?.state?.playing == true) "朗读中" else "朗读") {
                        speechPanel()
                    }
                    ReaderTool(Modifier.weight(1f), Glyph.MORE, "更多") { sheet = "more" }
                }
            }
        }
    }
    browser?.let { web ->
        toolbarRect?.let { SelectionMenu(it, web, ::action) }
        if (paragraphs) ParagraphPicker(web, { paragraphs = false }) {
            paragraphs = false
            model.makeExcerpt(record(lastAnchor ?: TextAnchor()), it, page)
        }
    }
    extended?.let { (unit, selection) ->
        LibrarySheet(onDismissRequest = { extended = null }, expanded = true) {
            Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).padding(bottom = 18.dp)) {
                SectionTitle(when (unit) {
                    "sentence" -> "已选整句"
                    "paragraph" -> "已选整段"
                    else -> "已选正文"
                })
                Text(selection.text, Modifier.fillMaxWidth().heightIn(max = 224.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyLarge)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("书摘", "复制", "高亮", "笔记", "复制引文", "分享文字", "朗读选段",
                        "从这里朗读", "篇内查找", "全库搜索").forEach { label ->
                        val use = {
                            extended = null
                            action(label, if (label == "从这里朗读") selection else selection.copy(cursor = null))
                        }
                        if (label == "书摘") Button(onClick = use) { Text("制作书摘") }
                        else TextButton(onClick = use) { Text(label) }
                    }
                }
            }
        }
    }
    selectedMark?.let { savedMark ->
        LibrarySheet(onDismissRequest = { selectedMark = null }, expanded = true) {
            Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                SectionTitle("阅读标记")
                Text(savedMark.selection, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (savedMark.note.isNotBlank()) {
                    Text("我的笔记", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    Text(savedMark.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                EntryRow("制作书摘", icon = Glyph.EXCERPT) {
                    selectedMark = null
                    model.makeExcerpt(record(TextAnchor(savedMark.anchor)), savedMark.selection, page, savedMark.note)
                }
                EntryRow("编辑笔记", icon = Glyph.NOTES) { selectedMark = null; editMark = savedMark }
            }
        }
    }
    editMark?.let { savedMark ->
        NoteDialog("编辑笔记", initial = savedMark.note, dismiss = { editMark = null }) { draft ->
            model.action { model.library.editMark(savedMark.copy(anchor = anchorPrefix + savedMark.anchor), draft) }
            editMark = null
        }
    }
    if (sheet.isNotEmpty()) LibrarySheet(onDismissRequest = { sheet = "" }, expanded = true,
        onNavigateUp = if (sheet == "information") ({ sheet = "more" }) else null) {
        when (sheet) {
            "more", "information", "theme" -> PanelPages(if (sheet == "information") sheet else "") { child ->
                Column(Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                    when (if (sheet == "theme") sheet else child) {
                        "theme" -> {
                            SectionTitle("阅读主题")
                            AppearanceOptions(model, preferences)
                        }
                        "information" -> {
                            PublicationHeader("文献信息", { sheet = "more" })
                            SelectionContainer {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(page.title, style = MaterialTheme.typography.titleLarge)
                                    listOf(page.details.attribution, page.details.rights).filter(String::isNotBlank).forEach { Text(it) }
                                    Text(page.ref.original, style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TextButton(onClick = { sheet = ""; capture(openOriginal) }) { Text("打开原网页") }
                        }
                        else -> {
                            SectionTitle("阅读操作")
                            if (previousAction != null || nextAction != null) Row(Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(enabled = previousAction != null, onClick = { sheet = ""; previousAction?.let { capture(it) } }) { Text("上一章") }
                                TextButton(enabled = nextAction != null, onClick = { sheet = ""; nextAction?.let { capture(it) } }) { Text("下一章") }
                            }
                            // Both toolbar entry points expose the same actions, including EPUB search.
                            val actions = listOf<Triple<Glyph, String, () -> Unit>>(
                                Triple(if (saved) Glyph.SAVED else Glyph.MARK, if (saved) "取消收藏" else "收藏文献") { favorite() },
                                Triple(Glyph.FIND, if (searching) "关闭查找" else "篇内查找") { sheet = ""; searching = !searching },
                                Triple(Glyph.BOOK, "沉浸阅读") { sheet = ""; searching = false; immersive = true },
                                Triple(Glyph.EXCERPT, "选段制作书摘") { sheet = ""; paragraphs = true },
                                Triple(Glyph.DOWNLOAD, if (page.downloaded) "管理下载" else "离线下载") { sheet = ""; download() },
                                Triple(Glyph.LINK, "导出与分享") { sheet = ""; model.exports.open(page.ref.path, page, asText = true) }
                            )
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                val labelSize = MaterialTheme.typography.labelMedium.fontSize
                                val cellWidth = with(LocalDensity.current) { labelSize.toDp() * 6 + 10.dp }
                                val columns = if (maxWidth >= cellWidth * 3) 3 else 2
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    actions.chunked(columns).forEach { group ->
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            group.forEach { (glyph, label, run) ->
                                                ReaderTool(Modifier.weight(1f), glyph, label, action = run)
                                            }
                                        }
                                    }
                                }
                            }
                            if (searchBook != null) EntryRow("全书查找", icon = Glyph.FIND) { sheet = ""; capture(searchBook) }
                            EntryRow("文献信息", icon = Glyph.NOTES) { sheet = "information" }
                            EntryRow("内容来源与刷新", icon = Glyph.REFRESH) { sheet = ""; capture(chooseSource) }
                            EntryRow("分享原文链接", icon = Glyph.LINK) { sheet = ""; shareText(context, page.ref.original, "分享文献") }
                            EntryRow("打开原网页", icon = Glyph.SYSTEM) { sheet = ""; capture(openOriginal) }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { sheet = ""; browser?.selection { mark(it, false) } }) { Text("高亮选文") }
                                TextButton(onClick = { sheet = ""; browser?.selection { mark(it, true) } }) { Text("选文笔记") }
                            }
                        }
                    }
                }
            }
            "contents" -> Column {
                val place = location
                if (place != null && !place.atFootnote) {
                    var draft by remember { mutableStateOf<Float?>(null) }
                    val percent = draft ?: place.progress.toFloat()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("本章", style = MaterialTheme.typography.labelLarge)
                        ReadingSlider(percent, { draft = it }, Modifier.weight(1f).semantics { contentDescription = "本章阅读进度" },
                            valueRange = 0f..100f, onValueChangeFinished = {
                                draft?.let { browser?.seekPercent(it.toInt()) }
                                draft = null
                            })
                        Text("${percent.toInt()}%", style = MaterialTheme.typography.labelLarge)
                    }
                }
                ReaderContents(visibleHeadings, siblings, visibleSection, activeChapter,
                    PaddingValues(start = 19.dp, end = 19.dp, bottom = 30.dp), ::jump) { chapter ->
                    sheet = ""
                    capture { openChapter(chapter) }
                }
            }
            "appearance" -> Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 28.dp)) {
                SectionTitle("阅读排版")
                TypographyOptions(model, preferences)
                Text("轻点正文中间可隐藏或显示工具栏，返回键也可退出沉浸阅读。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> speaker?.let { voice ->
                val state = voice.state
                Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 28.dp)) {
                    SectionTitle("系统朗读")
                    Text(state.problem.ifBlank {
                        if (!state.ready) "正在准备中文语音" else if (state.localVoice) "中文语音可离线使用" else "当前系统语音需要联网"
                    }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!state.ready && state.problem.isNotBlank()) {
                        TextButton(onClick = {
                            runCatching { context.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS")) }
                                .onFailure { model.notice("请在手机设置中搜索“文字转语音”") }
                            sheet = ""
                        }) { Text("打开语音设置") }
                        return@Column
                    }
                    if (state.loading) LoadingPanel("正在读取后续段落")
                    else if (state.problem.isBlank() && (state.playing || state.canContinue)) {
                        Text(if (state.playing) "朗读位置会在正文中高亮显示" else "已暂停",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    } else if (state.spoken > 0 && state.problem.isBlank()) Text("本页朗读完毕")
                    SliderSetting("语速", preferences.speechRate, 65..160, "%") { model.action { model.settings.speechRate(it) } }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.playing) Button(onClick = voice::pause) { Text("暂停") }
                        else Button(onClick = {
                            val selected = pendingSpeech
                            if (selected != null) voice.start(selected.cursor, selected.text.takeIf { selected.cursor == null })
                            else if (state.canContinue) voice.resume() else voice.start()
                            pendingSpeech = null
                            sheet = ""
                        }, enabled = state.ready && browser != null && !state.loading) {
                            Text(when {
                                pendingSpeech?.cursor != null -> "从这里朗读"
                                pendingSpeech != null -> "朗读选段"
                                state.canContinue -> "继续朗读"
                                else -> "从当前位置朗读"
                            })
                        }
                        TextButton(onClick = voice::skip, enabled = state.canSkip) { Text("下一段") }
                        if (state.playing || state.canContinue) TextButton(onClick = voice::stop) { Text("停止") }
                    }
                }
            }
        }
    }
    footnote?.let { original ->
        val dismiss = { footnote = null }
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        LibrarySheet(onDismissRequest = dismiss, expanded = true) { close ->
            Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 20.dp)) {
                SectionTitle(if (original.label.isBlank()) "原文注释" else "原文注释 ${original.label}")
                val size = preferences.fontSize.coerceIn(16, 26)
                SelectionContainer(
                    Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = windowHeight * .48f)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(original.text.ifBlank { "可在文内查看这条注释。" }, fontSize = size.sp,
                        lineHeight = (size * preferences.lineHeight / 100f).sp)
                }
                if (original.shortened) Text("完整内容可在原注位置阅读", color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = close) { Text("返回正文") }
                    TextButton(onClick = {
                        dismiss()
                        browser?.jumpToFootnote(original.index)
                    }) { Text("定位到原注") }
                }
            }
        }
    }
    note?.let { selection ->
        NoteDialog("添加笔记", selection = selection.text, dismiss = { note = null }) { draft ->
            model.action {
                model.library.addMark(record(selection.anchor), selection.text, draft)
                model.notice("笔记已保存")
            }
            note = null
        }
    }
}

@Composable
private fun ReaderContents(
    headings: List<Heading>, chapters: List<Chapter>, activeSection: Int, activeChapter: Int, padding: PaddingValues,
    jump: (Heading) -> Unit, open: (Chapter) -> Unit
) {
    val selectedRow = when {
        activeSection >= 0 -> 1 + activeSection
        activeChapter >= 0 -> 1 + headings.size + activeChapter
        else -> 0
    }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = (selectedRow - 1).coerceAtLeast(0))
    LaunchedEffect(selectedRow) {
        if (selectedRow > 0 && !scroll.isScrollInProgress && scroll.layoutInfo.visibleItemsInfo.none { it.index == selectedRow }) {
            scroll.scrollToItem(selectedRow - 1)
        }
    }
    LazyColumn(state = scroll, contentPadding = padding) {
        item { SectionTitle("目录") }
        items(headings.size, key = { "section-" + headings[it].id }) { index ->
            val heading = headings[index]
            val active = index == activeSection
            Column(Modifier.padding(start = (heading.level - 1).coerceIn(0, 4).times(10).dp)) {
                EntryRow(heading.title, if (active) "当前阅读位置" else "", Glyph.TOC, current = active, ordinal = index + 1) { jump(heading) }
            }
        }
        items(chapters.size, key = { "chapter-$it-" + chapters[it].ref.key }) { index ->
            val chapter = chapters[index]
            val active = activeSection < 0 && index == activeChapter
            Column(Modifier.padding(start = (chapter.level - 1).coerceIn(0, 4).times(10).dp)) {
                if (chapter.navigable) EntryRow(chapter.title, if (active) "当前阅读位置" else "", current = active) { open(chapter) }
                else Text(chapter.title, Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
        if (headings.isEmpty() && chapters.isEmpty()) item { Text("这一页没有章节标题") }
    }
}
