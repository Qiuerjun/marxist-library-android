package app.marxistlibrary.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.settings.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Wrap as a group instead of cutting off the last category on narrow phones.
@Composable
internal fun LibraryTabs(labels: List<String>, selected: String, choose: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val font = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() }
        val width = maxOf(52.dp, font * labels.maxOf { it.length } + 6.dp)
        val columns = if (width * labels.size <= maxWidth) labels.size else (labels.size + 1) / 2
        val motion = LocalMotion.current
        val position by animateFloatAsState(labels.indexOf(selected).coerceAtLeast(0).toFloat(),
            tween(if (motion.moves && columns == labels.size) motion.duration(210) else 0))
        val primary = MaterialTheme.colorScheme.primary
        Column {
            labels.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().drawBehind {
                    val baseline = size.height - 2.dp.toPx()
                    if (selected in row) {
                        val index = if (columns == labels.size) position else row.indexOf(selected).toFloat()
                        val x = size.width * (index + .5f) / columns
                        val center = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                        val radius = minOf(17.dp.toPx(), size.width / columns * .34f)
                        drawLine(primary, Offset(center - radius, baseline), Offset(center + radius, baseline),
                            3.dp.toPx(), StrokeCap.Round)
                    }
                }) {
                    row.forEach { label ->
                        val active = label == selected
                        val color = if (active) primary else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(Modifier.weight(1f).selectable(active, role = Role.Tab) { choose(label) }
                            .heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text(label, color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            Spacer(Modifier.height(5.dp))
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

internal val homeTabs = listOf("文库" to Glyph.BOOK, "搜索" to Glyph.FIND, "书架" to Glyph.SHELF)

private suspend fun PagerState.selectTab(index: Int, motion: Motion) {
    if (motion.moves) animateScrollToPage(index, animationSpec = tween(motion.duration(285)))
    else scrollToPage(index)
}

@Composable
internal fun LibraryPages(
    pager: PagerState, visible: Boolean, model: LibraryModel, open: (DocumentRoute) -> Unit,
    download: (Int) -> Unit, settings: () -> Unit
) {
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val selected = pager.settledPage
    BackHandler(visible && selected != 0) { scope.launch { pager.selectTab(0, motion) } }
    LaunchedEffect(selected) { if (selected != 1) focus.clearFocus() }
    // Keep the search results between the two neighbouring tabs without starting a query at launch.
    var visitedSearch by remember { mutableStateOf(selected == 1) }
    LaunchedEffect(selected) { if (selected == 1) visitedSearch = true }
    val transition = LocalBookTransition.current
    HorizontalPager(
        state = pager, modifier = Modifier.fillMaxSize(),
        flingBehavior = if (motion.moves) PagerDefaults.flingBehavior(pager)
            else PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(motion.duration(100))),
        beyondViewportPageCount = if (visitedSearch) 1 else 0
    ) { index ->
        // A cover may be present on both the home page and the shelf.
        CompositionLocalProvider(LocalBookTransition provides transition.takeIf { selected == index }) {
            when (index) {
                0 -> CatalogScreen(model, open, { scope.launch { pager.selectTab(1, motion) } }, settings)
                1 -> SearchScreen(model, open, settings)
                2 -> ShelfScreen(model, open, download, settings, active = visible && selected == 2)
            }
        }
    }
}

internal fun tabPosition(x: Float, width: Int, count: Int, rtl: Boolean): Float {
    val fraction = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
    return ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, count - 1f)
}

@Composable
internal fun LibraryNavigation(pager: PagerState) {
    val tabs = homeTabs
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val presses = remember { List(tabs.size) { MutableInteractionSource() } }
    val pressed = presses.map { it.collectIsPressedAsState() }.any { it.value }
    var drag by remember { mutableStateOf<Float?>(null) }
    var settling by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }
    val selected by remember(pager) {
        derivedStateOf { drag?.roundToInt() ?: settling?.targetValue?.roundToInt() ?: pager.currentPage }
    }
    val lift = animateFloatAsState(if (motion.moves && (pressed || drag != null)) 1.1f else 1f,
        tween(motion.duration(125)))
    fun finishDrag(commit: Boolean) {
        val start = drag ?: return
        val target = if (commit) start.roundToInt() else pager.settledPage
        val snap = Animatable(start)
        settling = snap
        drag = null
        scope.launch {
            try {
                coroutineScope {
                    if (motion.moves) launch {
                        snap.animateTo(target.toFloat(), spring(.82f, Spring.StiffnessMediumLow))
                    } else snap.snapTo(target.toFloat())
                    pager.selectTab(target, motion)
                }
            } finally {
                if (settling === snap) settling = null
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    Surface {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()
            .pointerInput(pager, rtl, motion) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = tabPosition(it.x, size.width, tabs.size, rtl) },
                    onDragEnd = { finishDrag(true) },
                    onDragCancel = { finishDrag(false) }
                ) { change, _ ->
                    drag = tabPosition(change.position.x, size.width, tabs.size, rtl)
                }
            }.drawBehind {
                val indicator = drag ?: settling?.value ?: (pager.currentPage + pager.currentPageOffsetFraction)
                val width = size.width / tabs.size
                val x = width * (indicator + .5f)
                val center = if (layoutDirection == LayoutDirection.Ltr) x else size.width - x
                val half = minOf((if (compact) 68.dp else 34.dp).toPx() * lift.value, width * .46f)
                val baseline = if (compact) size.height / 2 else 22.dp.toPx()
                val radius = (baseline - 5.dp.toPx()) * lift.value
                drawRoundRect(colors.primaryContainer, Offset(center - half, baseline - radius),
                    Size(half * 2, radius * 2), CornerRadius(radius))
            }) {
            tabs.forEachIndexed { index, (label, glyph) ->
                val active = selected == index
                val color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                val item = Modifier.weight(1f).selectable(active, interactionSource = presses[index],
                    indication = ripple(), role = Role.Tab) {
                    scope.launch { pager.selectTab(index, motion) }
                }
                val caption: @Composable () -> Unit = {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = color,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
                if (compact) Row(item.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    GlyphIcon(glyph, color = color)
                    caption()
                } else Column(item.padding(top = 5.dp, bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) { GlyphIcon(glyph, color = color) }
                    Spacer(Modifier.height(2.dp))
                    caption()
                }
            }
        }
    }
}
