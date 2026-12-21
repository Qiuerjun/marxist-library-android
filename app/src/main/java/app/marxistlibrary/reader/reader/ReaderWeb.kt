package app.marxistlibrary.reader.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.graphics.toColorInt
import androidx.core.text.htmlEncode
import androidx.webkit.WebViewAssetLoader
import app.marxistlibrary.reader.Bookmark
import app.marxistlibrary.reader.settings.ReadingSettings
import app.marxistlibrary.reader.settings.ReaderFont
import app.marxistlibrary.reader.ui.ReaderColors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream

data class TextAnchor(val id: String = "", val quote: String = "", val offset: Int = 0) {
    fun json() = JSONObject().put("anchor", id).put("quote", quote).put("offset", offset)

    companion object {
        fun from(json: JSONObject) = TextAnchor(json.optString("anchor").take(500), json.optString("quote").take(190),
            json.optInt("offset").coerceAtLeast(0))
    }
}

data class ReaderSelection(val anchor: TextAnchor, val text: String, val cursor: SpeechCursor? = null)
internal data class ParagraphBatch(val rows: List<Pair<Int, String>>, val next: Int)
data class ReaderFootnote(val index: Int, val label: String, val text: String, val shortened: Boolean)
data class ReaderLocation(val anchor: TextAnchor, val progress: Int, val atFootnote: Boolean, val section: String,
    val chapter: String? = null)
data class SpokenText(val text: String, val block: Int, val offset: Int)
data class SpeechCue(val block: Int, val start: Int, val end: Int)
data class SpeechCursor(val block: Int, val offset: Int)
data class SpeechBatch(val chunks: List<SpokenText>, val next: SpeechCursor?)
data class ReaderAsset(val mime: String, val input: InputStream)

// Only this fixed local origin serves WebView content. Archive scripts are filtered before rendering.
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ReaderWeb(
    context: Context,
    title: String,
    html: String,
    asset: (String) -> ReaderAsset?,
    initialColors: ReaderColors,
    initialPreferences: ReadingSettings,
    initialFontScale: Float,
    private val onLink: (Uri) -> Unit,
    private val onPosition: (ReaderLocation) -> Unit,
    private val onFootnote: (ReaderFootnote) -> Unit,
    private val onSelection: (ReaderSelection, Boolean) -> Unit,
    private val onReady: (ReaderWeb) -> Unit,
    private val onRendererGone: (ReaderWeb) -> Unit,
    private val onFind: (Int, Int) -> Unit,
    private val onToggleTools: (hideOnly: Boolean) -> Unit = {}
) : WebView(context) {
    private var positionQueued = false
    private var previousTop: Int? = null
    private var previousWidth = 0
    private var exiting = false
    private val readScroll = Runnable { reportPosition() }
    private val highlightId = View.generateViewId()
    private val noteId = View.generateViewId()
    private val excerptId = View.generateViewId()
    internal var useLibraryMenu = false
    internal var onExcerpt: ((ReaderSelection) -> Unit)? = null
    internal var onMarked: ((Bookmark) -> Unit)? = null
    internal var onToolbar: ((Rect?) -> Unit)? = null
    internal var onExpanded: ((String, ReaderSelection) -> Unit)? = null
    internal var onProblem: ((String) -> Unit)? = null
    private var annotations = emptyList<Bookmark>()
    private var floating: ActionMode? = null

    internal fun systemToolbar() {
        (floating as? LibrarySelectionMode)?.useSystem()
    }

    internal fun finishSelection() { floating?.finish() }

    internal fun expand(unit: String) {
        // Chromium may end ActionMode as soon as JavaScript extends the range.
        // Snapshot both endpoints before losing focus, then show the same actions in a sheet.
        script("expanded(${JSONObject.quote(unit)})") { raw ->
            val data = parseObject(raw)
            val words = data?.optString("selection").orEmpty()
            when {
                data?.optBoolean("tooLong") == true -> onProblem?.invoke("选文超过 30000 个字符，请分段选取")
                data == null || words.isBlank() -> onProblem?.invoke("请重新选取正文")
                else -> {
                    val result = ReaderSelection(TextAnchor.from(data), words, data.optJSONObject("cursor")?.let {
                        SpeechCursor(it.getInt("block"), it.getInt("offset"))
                    })
                    finishSelection()
                    onExpanded?.invoke(unit, result)
                }
            }
        }
    }

    internal fun paragraphs(start: Int, deliver: (ParagraphBatch?) -> Unit) {
        script("excerptParagraphs($start)") { raw ->
            deliver(runCatching {
                val data = JSONObject(raw)
                val rows = data.getJSONArray("rows")
                ParagraphBatch(List(rows.length()) {
                    val row = rows.getJSONObject(it)
                    row.getInt("index") to row.getString("text")
                }, data.getInt("next"))
            }.getOrNull())
        }
    }
    private val callbacks = Handler(Looper.getMainLooper())
    private var ready = false
    private var rendererGone = false
    private var closed = false
    // The asset handler runs on WebView's request thread. Keep UTF-8 encoding off the UI thread.
    private val template by lazy { document(title, html) }

    init {
        // A wrap-content WebView can size 100vh to the whole article instead of the visible page.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.builtInZoomControls = false
        setBackgroundColor(initialColors.paper.toColorInt())
        settings.textZoom = textZoom(initialFontScale)
        // The renderer can paint before onPageFinished. Serve the same app-defined
        // variables in the blocking stylesheet without allowing inline archive CSS.
        val initialStyle = styleVariables(initialColors, initialPreferences).entries
            .joinToString("", "\n:root {", "}") { (name, value) -> "--$name:$value;" }
            .toByteArray(Charsets.UTF_8)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/reader/") { path ->
                when (path) {
                    "index.html" -> WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(template))
                    "wenkai.ttf" -> WebResourceResponse("font/ttf", null, context.assets.open("fonts/LXGWWenKaiLite-Regular.ttf"))
                    "layout.css" -> WebResourceResponse("text/css", "UTF-8",
                        SequenceInputStream(context.assets.open("reader.css"), ByteArrayInputStream(initialStyle)))
                    "notes.js" -> WebResourceResponse("application/javascript", "UTF-8", context.assets.open("reader-notes.js"))
                    "layout.js" -> WebResourceResponse("application/javascript", "UTF-8", context.assets.open("reader-layout.js"))
                    "runtime.js" -> WebResourceResponse("application/javascript", "UTF-8", context.assets.open("reader.js"))
                    else -> null
                }
            }
            .addPathHandler("/image/") { path -> asset(path)?.let { WebResourceResponse(it.mime, null, it.input) } }
            .build()
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                loader.shouldInterceptRequest(request.url) ?: missing()

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (!request.isForMainFrame) return true
                if (uri.scheme == "https" && uri.encodedAuthority == Host) {
                    if (uri.path == "/reader/index.html") return false
                    if (request.hasGesture() && uri.path == "/reader/tools" && ready) {
                        onToggleTools(uri.query == "hide")
                    }
                    val segments = uri.pathSegments
                    if (request.hasGesture() && segments.size == 3 && segments[0] == "reader" && segments[1] == "mark") {
                        annotations.getOrNull(segments.last().toIntOrNull() ?: -1)?.let { onMarked?.invoke(it) }
                        return true
                    }
                    if (request.hasGesture() && segments.size == 3 && segments[0] == "reader" && segments[1] == "note") {
                        segments[2].toIntOrNull()?.takeIf { it in 0 until 3000 }?.let(::previewFootnote)
                    }
                    if (request.hasGesture() && segments.size == 2 && segments[0] == "epub" &&
                        segments[1].toIntOrNull()?.let { it >= 0 } == true) onLink(uri)
                    return true
                }
                if (request.hasGesture() && (uri.scheme == "https" || uri.scheme == "http")) onLink(uri)
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!ready && !rendererGone && !closed && url.substringBefore('#') == Index) {
                    ready = true
                    onReady(this@ReaderWeb)
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                ready = false
                removeCallbacks(readScroll)
                if (!closed) onRendererGone(this@ReaderWeb)
                return true
            }
        }
        setOnScrollChangeListener { _, _, _, _, _ ->
            if (ready && !exiting && !positionQueued) {
                positionQueued = true
                postDelayed(readScroll, 140)
            }
        }
        setFindListener { index, count, complete -> if (complete) onFind(if (count == 0) 0 else index + 1, count) }
        loadUrl(Index)
    }

    fun contents(ids: List<String>) = script("contents(${JSONArray(ids)})")

    fun chapters(ids: List<String>) = script("chapters(${JSONArray(ids)})") { reportPosition() }

    fun go(anchor: TextAnchor, result: (Boolean) -> Unit = {}) {
        script("go(${anchor.json()})") {
            reportPosition()
            result(it == "true")
        }
    }

    fun readLocation(deliver: (ReaderLocation?) -> Unit) {
        script("position()") { raw ->
            deliver(parseObject(raw)?.let {
                ReaderLocation(TextAnchor.from(it), it.optInt("progress").coerceIn(0, 100),
                    it.optBoolean("atFootnote"), it.optString("section"), if (it.isNull("chapter")) null else it.getString("chapter"))
            })
        }
    }

    fun capture(deliver: (TextAnchor?) -> Unit) {
        readLocation { deliver(it?.anchor) }
    }

    private fun reportPosition() {
        removeCallbacks(readScroll)
        positionQueued = false
        if (!exiting) readLocation { if (!exiting) it?.let(onPosition) }
    }

    fun selection(withCursor: Boolean = false, deliver: (ReaderSelection?) -> Unit) {
        script("selection($withCursor)") { raw ->
            val value = parseObject(raw)
            if (value?.optBoolean("tooLong") == true) {
                onProblem?.invoke("选文超过 30000 个字符，请分段选取")
                return@script
            }
            deliver(if (value == null) null else value.optString("selection").takeIf(String::isNotBlank)?.let {
                ReaderSelection(TextAnchor.from(value), it, value.optJSONObject("cursor")?.let { cursor ->
                    SpeechCursor(cursor.getInt("block"), cursor.getInt("offset"))
                })
            })
        }
    }

    fun updateMarks(bookmarks: List<Bookmark>) {
        val data = JSONArray()
        annotations = bookmarks.filter { it.selection.isNotBlank() }
        annotations.forEach {
            data.put(TextAnchor(it.anchor, it.quote, it.offset).json().put("selection", it.selection))
        }
        script("marks($data)")
    }

    fun showSpeech(cue: SpeechCue?) {
        if (closed || rendererGone || exiting) return
        if (cue == null) script("speaking(null)")
        else script("speaking(${cue.block},${cue.start},${cue.end})")
    }

    fun spoken(cursor: SpeechCursor?, deliver: (SpeechBatch?) -> Unit) {
        val start = cursor?.let { JSONObject().put("block", it.block).put("offset", it.offset) }
        script("speech($start)") { raw ->
            val batch = runCatching {
                val response = JSONObject(raw)
                val values = response.getJSONArray("chunks")
                val chunks = (0 until values.length()).map { index ->
                    val value = values.getJSONObject(index)
                    SpokenText(value.getString("text"), value.getInt("block"), value.getInt("offset"))
                }
                val next = response.optJSONObject("next")?.let {
                    SpeechCursor(it.getInt("block"), it.getInt("offset"))
                }?.takeIf { it != cursor }
                SpeechBatch(chunks, next)
            }.getOrNull()
            deliver(batch)
        }
    }

    fun appearance(colors: ReaderColors, preferences: ReadingSettings, fontScale: Float, keepPosition: Boolean = true) {
        setBackgroundColor(colors.paper.toColorInt())
        settings.textZoom = textZoom(fontScale)
        val variables = JSONObject(styleVariables(colors, preferences))
        val motion = preferences.motion.moves && android.animation.ValueAnimator.areAnimatorsEnabled()
        script("gestures(${preferences.tapEdges},${preferences.autoHideTools},$motion)")
        script("typography($variables,$keepPosition)") { if (keepPosition) reportPosition() }
    }

    private fun previewFootnote(index: Int) {
        script("previewFootnote($index)") { raw ->
            parseObject(raw)?.let {
                onFootnote(ReaderFootnote(index, it.optString("label").take(60), it.optString("text").take(7500),
                    it.optBoolean("shortened")))
            }
        }
    }

    fun seekPercent(percent: Int) = script("seekPercent(${percent.coerceIn(0, 100)})") { reportPosition() }

    fun jumpToFootnote(index: Int) = script("jumpToFootnote($index)") { reportPosition() }

    fun returnFromFootnote() = script("returnFromFootnote()") { reportPosition() }

    fun retryImages() = script("reloadImages()")

    // Status bar and toolbar insets can change on separate frames. Compensate only in the
    // direction of the tools' movement, in WebView pixels. Column paging handles its own resize.
    internal fun alignReadingLine(top: Int, width: Int, immersive: Boolean, enabled: Boolean) {
        val last = previousTop
        val sameWidth = previousWidth == width
        previousTop = if (enabled) top else null
        previousWidth = width
        if (last == null || !enabled || !sameWidth || last == top || immersive != (top < last)) return
        if (ready && !closed && !rendererGone && !exiting && scrollY > 0) {
            scrollTo(scrollX, (scrollY + top - last).coerceAtLeast(0))
        }
    }

    fun pauseForExit() {
        exiting = true
        removeCallbacks(readScroll)
        positionQueued = false
        if (ready) onPause()
    }

    fun resumeAfterExit() {
        exiting = false
        if (ready) onResume()
    }

    fun close() {
        if (closed) return
        if (rendererGone) (floating as? LibrarySelectionMode)?.dispose() else finishSelection()
        floating = null
        closed = true
        ready = false
        removeCallbacks(readScroll)
        if (!rendererGone) stopLoading()
        destroy()
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
        if (type != ActionMode.TYPE_FLOATING) return super.startActionMode(callback, type)
        val actions = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (!callback.onCreateActionMode(mode, menu)) return false
                menu.add(0, highlightId, 10, "高亮")
                menu.add(0, noteId, 11, "添加笔记")
                if (onExcerpt != null) menu.add(0, excerptId, 12, "制作书摘")
                floating = mode
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = callback.onPrepareActionMode(mode, menu)

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId !in setOf(highlightId, noteId, excerptId)) return callback.onActionItemClicked(mode, item)
                selection { result ->
                    if (result != null && item.itemId == excerptId) onExcerpt?.invoke(result)
                    else if (result != null) onSelection(result, item.itemId == noteId)
                    mode.finish()
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (mode === floating) {
                    floating = null
                    onToolbar?.invoke(null)
                }
                callback.onDestroyActionMode(mode)
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, outRect)
                else super.onGetContentRect(mode, view, outRect)
            }
        }
        // A fast re-selection can replace a native menu with a local one before
        // the platform gets another startActionMode call to retire the old menu.
        floating?.finish()
        if (useLibraryMenu && onToolbar != null && callback is ActionMode.Callback2 &&
            !context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled) {
            val local = LibrarySelectionMode(this, actions, { onToolbar?.invoke(it) }) {
                super.startActionMode(it, type)
            }
            return local.takeIf { it.start() }
        }
        return super.startActionMode(actions, type)
    }

    private fun script(action: String, callback: ((String) -> Unit)? = null) {
        if (!ready) {
            callback?.invoke("")
            return
        }
        val expression = "window.archiveReader && window.archiveReader.$action"
        if (callback == null) {
            evaluateJavascript(expression, null)
            return
        }
        // A suspended renderer must not hold up leaving the page or changing chapters.
        var delivered = false
        val fallback = Runnable {
            delivered = true
            callback("")
        }
        callbacks.postDelayed(fallback, 700)
        evaluateJavascript(expression) {
            if (!delivered) {
                callbacks.removeCallbacks(fallback)
                delivered = true
                callback(if (ready) it.orEmpty() else "")
            }
        }
    }

    private fun parseObject(value: String): JSONObject? = runCatching { JSONObject(value) }.getOrNull()

    companion object {
        private fun textZoom(scale: Float) = (scale * 100).toInt().coerceIn(50, 250)

        private fun styleVariables(colors: ReaderColors, preferences: ReadingSettings) = mapOf(
            "paper" to colors.paper, "ink" to colors.ink, "accent" to colors.accent, "rule" to colors.rule,
            "voice" to if (colors.dark) "rgba(103,204,187,.28)" else "rgba(43,145,129,.23)",
            "selection" to if (colors.dark) "rgba(255,185,151,.31)" else "rgba(167,70,38,.24)",
            "highlight" to if (colors.dark) "#654736" else "#FAD9A1",
            "size" to "${preferences.fontSize}px", "spacing" to (preferences.lineHeight / 100.0).toString(),
            "margin" to "${preferences.margin}px",
            "paragraph-gap" to "${preferences.paragraphSpacing / 100.0}em",
            "first-indent" to if (preferences.firstLineIndent) "2em" else "0em",
            "measure" to "${preferences.readingWidth.columns}em",
            "scheme" to if (colors.dark) "dark" else "light",
            "paged" to if (preferences.paged) "yes" else "no",
            "face" to when (preferences.font) {
                ReaderFont.SANS -> "sans-serif"
                ReaderFont.SERIF -> "'Noto Serif CJK SC','Noto Serif SC',serif"
                ReaderFont.KAI -> "WenKai,serif"
            }
        )

        const val Host = "appassets.androidplatform.net"
        private const val Index = "https://$Host/reader/index.html"

        private fun missing() = WebResourceResponse("text/plain", "UTF-8", 404, "Not found",
            mapOf("X-Content-Type-Options" to "nosniff"), ByteArrayInputStream(ByteArray(0)))

        private fun document(title: String, html: String): ByteArray = """
            <!doctype html><html lang="zh-CN"><head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1,minimum-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self'; base-uri 'none'; form-action 'none'">
            <title>${title.htmlEncode()}</title>
            <link rel="stylesheet" href="/reader/layout.css">
            </head><body>$html<script src="/reader/notes.js"></script>
            <script src="/reader/layout.js"></script><script src="/reader/runtime.js"></script></body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }
}
