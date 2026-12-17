package app.marxistlibrary.reader.ui

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

internal val LocalTabPage = compositionLocalOf<TabCovers.Page?> { null }

// A direct switch keeps both lazy lists in the pager. Their covers share a NavEntry,
// so Navigation's sharedElement cannot match them as an entering/exiting pair.
internal class TabCovers(val layer: GraphicsLayer, val source: Int) {
    val pages = List(3) { Page(it) }
    val featured get() = pages.first().books.keys.singleOrNull()

    inner class Page(val index: Int) {
        var root: LayoutCoordinates? = null
        val books = mutableStateMapOf<String, LayoutCoordinates>()

        fun bounds(path: String): Rect? {
            val parent = root?.takeIf { it.isAttached } ?: return null
            val book = books[path]?.takeIf { it.isAttached } ?: return null
            val rect = parent.localBoundingBoxOf(book, clipBounds = false)
            return rect.takeIf { !it.isEmpty && it.top >= 0 && it.bottom <= parent.size.height }
        }

        fun Modifier.tabCover(path: String): Modifier {
            if (path.isBlank()) return this
            return onPlaced {
                // Resolving a chapter may replace its provisional path with the book path.
                if (index == 0 && path !in books) books.clear()
                books[path] = it
            }.drawWithContent {
                if (path != featured || pages.first().bounds(path) == null || pages.last().bounds(path) == null) {
                    drawContent()
                } else if (index == source) {
                    layer.record { this@drawWithContent.drawContent() }
                }
            }
        }
    }
}

internal fun Modifier.tabPage(index: Int, covers: TabCovers?, pager: PagerState): Modifier {
    if (covers == null) return this
    // Compress two pages of travel into one, leaving the search state in place.
    if (index == 1) return layout { measurable, constraints ->
        val page = measurable.measure(constraints)
        layout(page.width, page.height) { /* Keep Search composed but outside the hit test. */ }
    }
    return offset {
        val distance = pager.currentPage + pager.currentPageOffsetFraction - index
        IntOffset((pager.layoutInfo.pageSize * distance / 2).roundToInt(), 0)
    }.onPlaced { covers.pages[index].root = it }
}

internal fun Modifier.drawTabCover(covers: TabCovers?, pager: PagerState): Modifier {
    if (covers == null) return this
    return drawWithContent {
        drawContent()
        val path = covers.featured ?: return@drawWithContent
        val home = covers.pages.first().bounds(path) ?: return@drawWithContent
        val shelf = covers.pages.last().bounds(path) ?: return@drawWithContent
        val progress = (pager.currentPage + pager.currentPageOffsetFraction) / 2
        val rect = lerp(home, shelf, progress)
        val original = if (covers.source == 0) home else shelf
        withTransform({
            translate(rect.left, rect.top)
            scale(rect.width / original.width, rect.height / original.height, Offset.Zero)
        }) { drawLayer(covers.layer) }
    }
}
