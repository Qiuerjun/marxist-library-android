package app.marxistlibrary.reader.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import android.text.format.Formatter
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.catalog.ArchiveProgress
import app.marxistlibrary.reader.catalog.OpenPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class Glyph {
    BOOK, SHELF, FIND, SETTINGS, BACK, NEXT, DOWNLOAD, MARK, MORE, TOC, TYPE, NOTES, REFRESH, LINK, SPEAK, CLOSE,
    CHECK, CLOCK, WARNING, OFFLINE, GRID, THEME, SAVED, SORT, COPY, EXCERPT, HIGHLIGHT, SYSTEM
}

// The two tab outlines are recoloured on every drag frame. Keep their paths in
// 24-unit coordinates so all sizes can share the same geometry.
private val bookOutline by lazy {
    Path().apply {
        moveTo(12f, 6f)
        lineTo(7f, 3f)
        lineTo(3f, 4f)
        lineTo(3f, 18f)
        lineTo(7f, 17f)
        lineTo(12f, 20f)
        lineTo(17f, 17f)
        lineTo(21f, 18f)
        lineTo(21f, 4f)
        lineTo(17f, 3f)
        lineTo(12f, 6f)
        lineTo(12f, 20f)
        moveTo(6f, 8f)
        lineTo(9f, 9f)
        moveTo(15f, 9f)
        lineTo(18f, 8f)
    }
}
private val shelfOutline by lazy {
    Path().apply {
        moveTo(3f, 18f)
        lineTo(3f, 4f)
        lineTo(8f, 4f)
        lineTo(8f, 18f)
        lineTo(8f, 7f)
        lineTo(13f, 7f)
        lineTo(13f, 18f)
        moveTo(16f, 18f)
        lineTo(14f, 4f)
        lineTo(18f, 3f)
        lineTo(22f, 17f)
        moveTo(2f, 20f)
        lineTo(22f, 20f)
    }
}
private val tabStroke = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
fun GlyphIcon(
    glyph: Glyph, label: String? = null, size: Dp = 22.dp,
    color: Color = MaterialTheme.colorScheme.onSurface, tint: ColorProducer? = null
) {
    val semantics = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    Canvas(Modifier.size(size).then(semantics)) {
        val ink = tint?.invoke() ?: color
        val unit = this.size.width / 24
        val stroke = 1.65f * unit
        fun line(x: Int, y: Int, a: Int, b: Int) =
            drawLine(ink, Offset(unit * x, unit * y), Offset(unit * a, unit * b), stroke, StrokeCap.Round)
        fun outline(vararg points: Pair<Int, Int>) {
            val path = Path().apply {
                moveTo(points.first().first * unit, points.first().second * unit)
                points.drop(1).forEach { lineTo(it.first * unit, it.second * unit) }
            }
            drawPath(path, ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        fun dot(x: Int, y: Int) = drawCircle(ink, 1.15f * unit, Offset(unit * x, unit * y))
        when (glyph) {
            Glyph.COPY -> {
                outline(14 to 5, 14 to 2, 3 to 2, 3 to 16, 6 to 16)
                outline(8 to 7, 20 to 7, 20 to 22, 8 to 22, 8 to 7)
            }
            Glyph.EXCERPT -> {
                outline(3 to 4, 21 to 4, 21 to 20, 3 to 20, 3 to 4)
                outline(7 to 10, 10 to 10, 10 to 13, 8 to 15)
                outline(14 to 10, 17 to 10, 17 to 13, 15 to 15)
            }
            Glyph.HIGHLIGHT -> {
                outline(5 to 16, 16 to 3, 21 to 8, 9 to 19, 5 to 16)
                line(2, 22, 20, 22)
            }
            Glyph.SYSTEM -> {
                outline(6 to 7, 6 to 3, 18 to 3, 18 to 21, 6 to 21, 6 to 7)
                line(10, 17, 14, 17)
            }
            Glyph.SORT -> {
                line(6, 4, 6, 20)
                outline(2 to 16, 6 to 20, 10 to 16)
                line(11, 5, 22, 5)
                line(11, 10, 19, 10)
                line(13, 15, 16, 15)
            }
            Glyph.THEME -> {
                drawCircle(ink, 8.5f * unit, Offset(12 * unit, 12 * unit), style = Stroke(stroke))
                drawArc(ink, -90f, 180f, true, Offset(3.5f * unit, 3.5f * unit), Size(17 * unit, 17 * unit))
            }
            Glyph.SAVED -> drawPath(Path().apply {
                moveTo(6 * unit, 3 * unit)
                lineTo(18 * unit, 3 * unit)
                lineTo(18 * unit, 21 * unit)
                lineTo(12 * unit, 16 * unit)
                lineTo(6 * unit, 21 * unit)
                close()
            }, ink)
            Glyph.GRID -> {
                for (x in listOf(3, 14)) for (y in listOf(3, 14)) {
                    outline(x to y, x + 7 to y, x + 7 to y + 7, x to y + 7, x to y)
                }
            }
            Glyph.BOOK, Glyph.SHELF -> scale(unit, pivot = Offset.Zero) {
                drawPath(if (glyph == Glyph.BOOK) bookOutline else shelfOutline, ink, style = tabStroke)
            }
            Glyph.FIND -> {
                drawCircle(ink, 6.5f * unit, Offset(10 * unit, 10 * unit), style = Stroke(stroke))
                line(15, 15, 21, 21)
            }
            Glyph.SETTINGS -> {
                line(3, 6, 21, 6); line(3, 12, 21, 12); line(3, 18, 21, 18)
                line(8, 3, 8, 9); line(16, 9, 16, 15); line(10, 15, 10, 21)
            }
            Glyph.BACK -> outline(14 to 5, 7 to 12, 14 to 19)
            Glyph.NEXT -> outline(9 to 5, 16 to 12, 9 to 19)
            Glyph.DOWNLOAD -> {
                line(12, 3, 12, 15); outline(7 to 11, 12 to 16, 17 to 11)
                outline(4 to 16, 4 to 21, 20 to 21, 20 to 16)
            }
            Glyph.MARK -> outline(6 to 21, 6 to 3, 18 to 3, 18 to 21, 12 to 16, 6 to 21)
            Glyph.MORE -> { dot(5, 12); dot(12, 12); dot(19, 12) }
            Glyph.TOC -> {
                dot(4, 6); dot(4, 12); dot(4, 18)
                line(8, 6, 21, 6); line(8, 12, 21, 12); line(8, 18, 21, 18)
            }
            Glyph.TYPE -> {
                outline(2 to 8, 2 to 5, 14 to 5, 14 to 8)
                line(8, 5, 8, 19); line(5, 19, 11, 19)
                line(13, 11, 22, 11); line(13, 15, 22, 15); line(15, 19, 22, 19)
            }
            Glyph.NOTES -> {
                outline(18 to 13, 18 to 3, 4 to 3, 4 to 21, 16 to 21)
                outline(10 to 17, 20 to 7, 22 to 9, 12 to 19, 9 to 20, 10 to 17)
            }
            Glyph.REFRESH -> {
                drawArc(ink, 10f, 280f, false, Offset(4 * unit, 4 * unit), Size(16 * unit, 16 * unit), style = Stroke(stroke, cap = StrokeCap.Round))
                outline(15 to 7, 21 to 7, 21 to 2)
            }
            Glyph.LINK -> {
                outline(12 to 4, 4 to 4, 4 to 20, 20 to 20, 20 to 12)
                outline(15 to 3, 21 to 3, 21 to 9); line(12, 12, 21, 3)
            }
            Glyph.SPEAK -> { outline(3 to 9, 7 to 9, 12 to 5, 12 to 19, 7 to 15, 3 to 15, 3 to 9); outline(16 to 8, 19 to 12, 16 to 16); outline(19 to 4, 23 to 12, 19 to 20) }
            Glyph.CLOSE -> { line(6, 6, 18, 18); line(6, 18, 18, 6) }
            Glyph.CHECK -> outline(5 to 12, 10 to 17, 20 to 7)
            Glyph.CLOCK -> {
                drawCircle(ink, 8.5f * unit, Offset(12 * unit, 12 * unit), style = Stroke(stroke))
                outline(12 to 7, 12 to 12, 16 to 14)
            }
            Glyph.WARNING -> {
                outline(12 to 3, 22 to 21, 2 to 21, 12 to 3)
                line(12, 9, 12, 14)
                dot(12, 17)
            }
            Glyph.OFFLINE -> {
                outline(4 to 8, 8 to 6, 12 to 5, 16 to 6, 20 to 8)
                outline(7 to 12, 12 to 10, 17 to 12)
                dot(12, 17)
                line(4, 3, 21, 20)
            }
        }
    }
}

@Composable
fun IconAction(glyph: Glyph, description: String, enabled: Boolean = true, action: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    IconButton(onClick = action, enabled = enabled, interactionSource = source,
        modifier = Modifier.pressScale(source, .91f).semantics { contentDescription = description }) {
        GlyphIcon(glyph, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Toolbar(title: String, back: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    TopAppBar(
        expandedHeight = if (compact) 52.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
        // Older WebViews can paint over earlier siblings while the first page is being laid out.
        modifier = Modifier.zIndex(1f),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = if (back == null)
            MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface),
        title = {
            Crossfade(title, animationSpec = tween(LocalMotion.current.duration(145))) { label ->
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                    style = when {
                        compact -> MaterialTheme.typography.titleMedium
                        back == null && label != "文库" -> MaterialTheme.typography.headlineMedium
                        else -> MaterialTheme.typography.titleLarge
                    })
            }
        },
        navigationIcon = { if (back != null) IconAction(Glyph.BACK, "返回", action = back) },
        actions = { actions() }
    )
}

@Composable
fun SectionTitle(title: String, actionLabel: String? = null, action: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (actionLabel != null) TextButton(onClick = action) {
            Text(actionLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun matchedText(value: String, query: String): AnnotatedString {
    val accent = MaterialTheme.colorScheme.primary
    return remember(value, query, accent) {
        val term = query.trim()
        val first = if (term.isEmpty()) -1 else value.indexOf(term, ignoreCase = true)
        if (first < 0) AnnotatedString(value) else buildAnnotatedString {
            append(value)
            addStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold), first, first + term.length)
        }
    }
}

@Composable
fun EntryRow(
    title: String, description: String = "", icon: Glyph = Glyph.BOOK, current: Boolean = false,
    type: String = "", query: String = "", ordinal: Int? = null, onClick: () -> Unit
) {
    Surface(onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 62.dp).then(if (current) Modifier.semantics { selected = true } else Modifier),
        shape = RoundedCornerShape(8.dp),
        color = if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val iconColor = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            if (ordinal == null) GlyphIcon(icon, color = iconColor)
            else Text(ordinal.toString().padStart(2, '0'), Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Serif, color = iconColor)
            Column(Modifier.weight(1f)) {
                Text(matchedText(title, query), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (type.isNotBlank()) {
                    Surface(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp)) {
                        Text(type, Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (description.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(matchedText(description, query), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            GlyphIcon(Glyph.NEXT, size = 16.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal class CoverImages : LruCache<String, CoverImages.Entry>(6 * 1024 * 1024) {
    data class Entry(val file: File, val modified: Long, val target: Int, val image: ImageBitmap, val bytes: Int)

    override fun sizeOf(key: String, value: Entry) = maxOf(16 * 1024, value.bytes)

    suspend fun decode(file: File, previous: Entry?, target: Int): Entry? = withContext(Dispatchers.IO) {
        val modified = file.lastModified()
        if (modified != 0L && previous?.file == file && previous.modified == modified && previous.target == target) {
            return@withContext previous
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        val edge = maxOf(bounds.outWidth, bounds.outHeight)
        while (edge / sample > 512 || edge / sample / 2 >= target) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@withContext null
        Entry(file, modified, target, bitmap.asImageBitmap(), bitmap.allocationByteCount)
    }
}

@Composable
internal fun sourceCover(model: LibraryModel, path: String, page: OpenPage? = null, cachedOnly: Boolean = false): CoverImages.Entry? =
    key(model, path, page?.onlinePreview == true) {
        val archive = model.archive
        val cache = model.covers
        val preview = page?.onlinePreview == true
        // The grid has the tallest cover. Lower-density tablets show many more books at once.
        val target = with(LocalDensity.current) { 138.dp.roundToPx().coerceIn(1, 512) }
        val initial = remember { if (preview) null else cache.get(path) }
        produceState(initial, page?.details?.cover, page?.digest, cachedOnly, target) {
            // A seed directory has no image metadata. Keep the shelf bitmap until the real page arrives.
            if (page != null && page.digest.isBlank() && page.details.cover == null) return@produceState
            val previous = value
            val file = try {
                when {
                    cachedOnly -> archive.cachedCover(path)
                    page != null -> archive.coverFile(page)
                    else -> archive.coverFile(path)
                }
            } catch (_: IOException) {
                null
            }
            val resolved = file?.let { cache.decode(it, previous, target) }
            if (!preview) {
                if (resolved != null) cache.put(path, resolved)
                else if (previous != null && cache.get(path) === previous) cache.remove(path)
            }
            value = resolved
        }.value
    }

private fun verticalCoverText(text: String, limit: Int): String? {
    val label = text.trim()
    if (label.length !in 2..limit || !label.all { it in '\u3400'..'\u9fff' || it == '〇' }) return null
    return label.toList().joinToString("\n")
}

internal data class VerticalCover(val title: String, val author: String?, val titleInset: Dp)

internal fun verticalCover(title: String, author: String, width: Dp): VerticalCover? {
    val lettering = verticalCoverText(title, 8) ?: return null
    val signature = verticalCoverText(author, 5)
    // A shared cover changes size in flight. Only its content can decide the column layout.
    return VerticalCover(lettering, signature, width * if (signature != null) .26f else .04f)
}

private val bindingColors = listOf(
    Color(0xFF84312D), Color(0xFF425C55), Color(0xFF414D64), Color(0xFF79553B), Color(0xFF674658)
)

@Composable
fun BookCover(
    title: String, width: Dp, height: Dp, modifier: Modifier = Modifier,
    author: String = "", cover: ImageBitmap? = null
) {
    val shape = RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp, topStart = 2.dp, bottomStart = 2.dp)
    val binding = bindingColors[Math.floorMod(title.hashCode(), bindingColors.size)]
    val foil = Color(0xFFFFF0CD)
    val base = lerp(binding, MaterialTheme.colorScheme.primary, .08f)
    Surface(
        modifier = Modifier.size(width, height).then(modifier).clearAndSetSemantics { }.shadow(2.dp, shape).drawWithCache {
            val spine = Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = .18f), .045f to Color.White.copy(alpha = .14f),
                .069f to Color.Black.copy(alpha = .12f), .09f to Color.Transparent, 1f to Color.Transparent
            )
            onDrawWithContent {
                drawContent()
                if (cover == null) {
                    drawRect(spine)
                    drawRect(foil.copy(alpha = .55f), Offset(size.width * .13f, size.height * .075f),
                        Size(size.width * .78f, size.height * .85f), style = Stroke(.65.dp.toPx()))
                }
            }
        }, shape = shape, color = if (cover == null) base else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = foil
    ) {
        if (cover != null) {
            Image(cover, "原网页封面", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else Box(Modifier.fillMaxSize()) {
            val vertical = remember(title, author, width) { verticalCover(title, author, width) }
            val density = LocalDensity.current
            // The adjacent title scales with font preferences. Lettering on the binding fits its physical bounds.
            val letter = if (vertical == null) width * .139f
                else minOf(width * .176f, height * .69f / (title.trim().length * 1.13f))
            val style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif,
                fontSize = with(density) { letter.toSp() }, lineHeight = with(density) { (letter * 1.13f).toSp() },
                letterSpacing = with(density) { 0.dp.toSp() }, textAlign = TextAlign.Center)
            if (vertical != null) {
                Text(vertical.title, Modifier.align(Alignment.Center).padding(start = vertical.titleInset),
                    style = style, softWrap = false)
                vertical.author?.let { signature ->
                    Text(signature, Modifier.align(Alignment.Center).padding(end = vertical.titleInset),
                        style = style.copy(fontWeight = FontWeight.Normal, fontSize = with(density) { (width * .108f).toSp() },
                            lineHeight = with(density) { (width * .14f).toSp() }), softWrap = false)
                }
            } else {
                Text(title, Modifier.align(Alignment.Center).padding(start = width * .18f, end = width * .14f),
                    style = style.copy(lineBreak = LineBreak.Heading), maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun MessagePanel(message: String, detail: String = "", action: String? = null, onAction: () -> Unit = {},
                 alternate: String? = null, onAlternate: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(13.dp)) {
        GlyphIcon(Glyph.BOOK, size = 38.dp, color = MaterialTheme.colorScheme.primary)
        Text(message, Modifier.semantics { heading() }, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotBlank()) Text(detail, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) Button(onClick = onAction) { Text(action) }
        if (alternate != null) TextButton(onClick = onAlternate) { Text(alternate) }
    }
}

@Composable
fun LoadingPanel(label: String = "正在载入", detail: String = "", progress: Float? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (progress == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(label, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null) Text("${(progress * 100).toInt()}%")
        }
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ArchiveLoadingPanel(progress: ArchiveProgress, label: String = progress.stage.label, item: String = "") {
    val context = LocalContext.current
    val bytes = if (progress.received > 0 || progress.total != null) {
        val read = Formatter.formatShortFileSize(context, progress.received)
        progress.total?.let { "$read / ${Formatter.formatShortFileSize(context, it)}" } ?: read
    } else ""
    LoadingPanel(label, listOf(item, bytes).filter(String::isNotBlank).joinToString("　"), progress.fraction)
}
