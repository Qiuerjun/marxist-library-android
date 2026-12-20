package app.marxistlibrary.reader.reader

import android.graphics.Rect
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import app.marxistlibrary.reader.excerpt.ExcerptLimit
import app.marxistlibrary.reader.excerpt.excerpts
import app.marxistlibrary.reader.ui.*

private val tools = listOf("复制" to Glyph.COPY, "高亮" to Glyph.HIGHLIGHT, "笔记" to Glyph.NOTES,
    "书摘" to Glyph.EXCERPT, "系统" to Glyph.SYSTEM, "更多" to Glyph.MORE)

@Composable
internal fun SelectionMenu(rect: Rect, web: ReaderWeb, choose: (String, ReaderSelection) -> Unit) {
    var extra by remember(web) { mutableStateOf(false) }
    val margin = with(LocalDensity.current) { 12.dp.roundToPx() }
    val position = remember(rect, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize): IntOffset {
                val left = rect.centerX() - popupContentSize.width / 2
                val above = rect.top - popupContentSize.height - margin
                val below = rect.bottom + 3 * margin
                val y = if (above >= margin * 2 || below + popupContentSize.height > windowSize.height) above else below
                return IntOffset(left.coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin)),
                    y.coerceIn(margin * 2, maxOf(margin * 2, windowSize.height - popupContentSize.height - margin)))
            }
        }
    }
    fun act(action: String) {
        extra = false
        when (action) {
            "更多" -> extra = true
            "系统" -> web.systemToolbar()
            "选择整句" -> web.expand("sentence")
            "选择整段" -> web.expand("paragraph")
            "全选" -> web.expand("all")
            else -> web.selection(action == "从这里朗读") { result ->
                if (result != null) {
                    web.finishSelection()
                    choose(action, result)
                } else web.systemToolbar()
            }
        }
    }
    Popup(popupPositionProvider = position) {
        Surface(Modifier.widthIn(max = 402.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 5.dp) {
            Column {
                Row(Modifier.padding(horizontal = 3.dp, vertical = 4.dp)) {
                    tools.forEach { (label, icon) ->
                        Column(Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) {
                            if (label == "更多" && extra) extra = false else act(label)
                        }.heightIn(min = 52.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            val color = if (label == "书摘") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            GlyphIcon(icon, color = color, size = 20.dp)
                            Text(label, style = MaterialTheme.typography.labelLarge, color = color)
                        }
                    }
                }
                if (extra) FlowRow(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("选择整句", "选择整段", "全选", "复制引文", "分享文字", "分享原文链接", "朗读选段",
                        "从这里朗读", "篇内查找", "全库搜索").forEach { title ->
                        TextButton(onClick = { act(title) }) { Text(title) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ParagraphPicker(web: ReaderWeb, dismiss: () -> Unit, make: (String) -> Unit) {
    var start by remember { mutableIntStateOf(0) }
    val previous = remember { mutableStateListOf<Int>() }
    val picked = remember { mutableStateMapOf<Int, String>() }
    var batch by remember { mutableStateOf<ParagraphBatch?>(null) }
    var problem by remember { mutableStateOf("") }
    LaunchedEffect(start) {
        batch = null
        problem = ""
        val requested = start
        web.paragraphs(start) {
            if (requested == start) {
                batch = it
                if (it == null) problem = "无法读取段落，请返回正文后重试"
            }
        }
    }
    LibrarySheet(onDismissRequest = dismiss, expanded = true) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            PublicationHeader("选段制作书摘", dismiss) {
                TextButton(onClick = { make(excerpts(picked)) }, enabled = picked.isNotEmpty()) { Text("制作（${picked.size}）") }
            }
            Text("按原文顺序排列，跳过的段落用省略号标出。", style = MaterialTheme.typography.bodyMedium)
            if (problem.isNotBlank()) Text(problem, color = MaterialTheme.colorScheme.error)
            val data = batch
            if (data == null && problem.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (data != null) {
                Row {
                    if (previous.isNotEmpty()) TextButton(onClick = { start = previous.removeAt(previous.lastIndex) }) { Text("上一组") }
                    if (data.next >= 0) TextButton(onClick = { previous.add(start); start = data.next }) { Text("下一组") }
                }
                key(start) {
                    LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(data.rows, key = { it.first }) { (id, words) ->
                            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                .toggleable(id in picked, enabled = words.isNotEmpty(), role = Role.Checkbox) {
                                problem = ""
                                if (!it) picked.remove(id)
                                else if (excerpts(picked + (id to words)).length > ExcerptLimit) problem = "每次最多选择 30000 个字符"
                                else picked[id] = words
                            }.padding(vertical = 12.dp)) {
                                Checkbox(id in picked, null, enabled = words.isNotEmpty())
                                Text(words.ifEmpty { "本段过长，请回到正文选取部分文字" }, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
