package app.marxistlibrary.reader.export

import android.net.Uri
import app.marxistlibrary.reader.LibraryApp
import app.marxistlibrary.reader.catalog.Chapter
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.reader.EpubBook
import app.marxistlibrary.reader.sources.ArchiveRef
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class ExportState(
    val plan: ExportPlan? = null,
    val progress: String = "",
    val error: String = "",
    val result: ExportResult? = null,
    val minimized: Boolean = false,
    val saved: Boolean = false,
    val needNetwork: Boolean = false
)

internal class ExportSession(private val app: LibraryApp, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow<ExportState?>(null)
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var pending: (() -> Unit)? = null
    var link: String = ""
        private set
    private val directory get() = File(app.cacheDir, "exports")

    fun open(path: String, page: OpenPage? = null, selection: List<Chapter>? = null, asText: Boolean = false) {
        if (state.value != null) {
            minimize(false)
            return
        }
        link = page?.ref?.original ?: ArchiveRef(path).original
        fun prepare(network: Boolean) {
            mutable.value = ExportState(progress = "正在读取文献信息")
            job = scope.launch {
                try {
                    val plan = withContext(Dispatchers.IO) {
                        directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }
                            ?.forEach { it.deleteRecursively() }
                        val ref = ArchiveRef(path)
                        val root = page ?: if (!network && app.database.library().page(path) == null) {
                            app.archive.seedPreview(ref) ?: return@withContext null
                        } else app.exportPage(ref, network)
                        root.exportable()
                        val current = if (asText && root.format == PageFormat.DIRECTORY) root.copy(format = PageFormat.ARTICLE) else root
                        val meta = app.archive.entry(path)
                        val info = BookInfo(meta?.title?.takeIf { it.isNotBlank() } ?: current.title,
                            meta?.author?.ifBlank { null } ?: current.details.attribution)
                        val defaults = app.settings.exportDefaults()?.let {
                            runCatching { Json.decodeFromString<ExportOptions>(it) }.getOrNull()
                        } ?: ExportOptions()
                        val choices = when (current.format) {
                            PageFormat.DIRECTORY -> current.exportChapters()
                            PageFormat.EPUB -> runCatching {
                                EpubBook.open(requireNotNull(current.file)).chapters.map { Chapter(ref, it.title) }
                            }.getOrDefault(emptyList())
                            else -> listOf(Chapter(ref, info.name))
                        }
                        val original = current.format == PageFormat.PDF || current.format == PageFormat.EPUB
                        require(choices.isNotEmpty() || original) { "没有可导出的章节" }
                        val limited = path == "/chinese/" || meta?.category in setOf("作者", "专题", "词典", "全集") ||
                            choices.size > 100 || current.digest.isBlank()
                        val paths = selection?.map { it.ref.path }?.toSet()
                        val selected = choices.indices.filterTo(mutableSetOf()) {
                            if (paths != null) choices[it].ref.path in paths else !limited || current.format != PageFormat.DIRECTORY
                        }
                        val local = if (current.format != PageFormat.DIRECTORY) setOf(path) else
                            choices.map { it.ref.path }.chunked(400).flatMap { app.database.library().savedFormats(it) }.map { it.path }.toSet()
                        ExportPlan(current, info, choices, selected,
                            if (original) defaults.copy(format = Format.ORIGINAL, titleRule = "") else defaults, local)
                    }
                    mutable.value = if (plan == null) ExportState(needNetwork = true) else ExportState(plan)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    mutable.value = ExportState(error = error.message ?: "文献不可用")
                }
            }
        }
        pending = { prepare(true) }
        prepare(false)
    }

    fun fetch() = pending?.invoke()

    fun edit(plan: ExportPlan) {
        if (job?.isActive != true) {
            discard()
            mutable.value = ExportState(plan)
        }
    }

    fun minimize(value: Boolean) {
        mutable.value = state.value?.copy(minimized = value)
    }

    fun generate(plan: ExportPlan) {
        if (job?.isActive == true) return
        mutable.value = ExportState(plan, progress = "正在准备文档")
        job = scope.launch {
            val target = File(directory, UUID.randomUUID().toString())
            var complete = false
            var last = ""
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!plan.raw) app.settings.exportDefaults(Json.encodeToString(plan.options.defaults()))
                    check(target.mkdirs()) { "无法创建导出目录" }
                    val work = File(target, "work")
                    check(work.mkdir())
                    val release = app.archive.keepOpen(plan.page.ref.path)
                    try {
                        ExportTask(app, plan, work) { message ->
                            last = message
                            mutable.updateProgress(message)
                        }.generate(File(target, plan.filename))
                    } finally {
                        work.deleteRecursively()
                        release()
                    }
                }
                complete = true
                mutable.value = ExportState(plan, result = result, minimized = state.value?.minimized == true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val hint = error.message ?: "请检查文件与网络后重试"
                mutable.value = ExportState(plan, error = listOf(last, hint).filter { it.isNotBlank() }.joinToString("\n"),
                    minimized = state.value?.minimized == true)
            } finally {
                if (!complete) withContext(NonCancellable + Dispatchers.IO) { target.deleteRecursively() }
            }
        }
    }

    private fun MutableStateFlow<ExportState?>.updateProgress(message: String) {
        val before = value ?: return
        if (before.progress.isNotBlank()) compareAndSet(before, before.copy(progress = message))
    }

    fun save(uri: Uri) {
        val before = state.value ?: return
        val result = before.result ?: return
        if (job?.isActive == true) return
        mutable.value = before.copy(progress = "正在保存文件")
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    result.file.inputStream().use { input ->
                        val output = app.contentResolver.openOutputStream(uri, "w") ?: throw IOException()
                        output.use { input.copyChecked(it) { context.ensureActive() } }
                    }
                }
                mutable.value = before.copy(saved = true, error = "")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                mutable.value = before.copy(error = "未完整保存，请检查剩余空间并重新选择位置")
            }
        }
    }

    private val handedOff = mutableSetOf<File>()
    fun shared(file: File) { handedOff.add(file) }

    private fun discard() {
        state.value?.result?.file?.takeUnless { handedOff.remove(it) }?.let { file ->
            scope.launch(Dispatchers.IO) { file.parentFile?.deleteRecursively() }
        }
    }

    fun close() {
        job?.cancel()
        discard()
        mutable.value = null
        pending = null
    }
}
