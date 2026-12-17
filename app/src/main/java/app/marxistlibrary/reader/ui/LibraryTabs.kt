package app.marxistlibrary.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import app.marxistlibrary.reader.DocumentRoute
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.settings.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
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

internal class TabNavigation(val pager: PagerState) {
    var crossing by mutableStateOf(false)
        private set
    private var selection: Job? = null
    private var searchPending = false
    private var preview by mutableStateOf<Float?>(null)
    private var offset by mutableStateOf(Animatable(0f))
    var dragging by mutableStateOf(false)
        private set
    val position get() = preview?.let { (it + offset.value).coerceIn(0f, homeTabs.lastIndex.toFloat()) }
        ?: (pager.currentPage + pager.currentPageOffsetFraction)

    fun drag(value: Float, scope: CoroutineScope, motion: Motion) {
        // A drag can start away from the selected icon. Ease into the finger's position.
        if (!dragging) {
            dragging = true
            val initial = Animatable(if (motion.moves) position - value else 0f)
            offset = initial
            if (motion.moves) scope.launch { initial.animateTo(0f, tween(motion.duration(120))) }
        }
        preview = value
    }

    fun release(target: Float?, scope: CoroutineScope, motion: Motion) {
        if (!dragging) return
        dragging = false
        select(target?.roundToInt() ?: pager.settledPage, scope, motion)
    }

    fun select(index: Int, scope: CoroutineScope, motion: Motion) {
        // Do not reveal Search halfway through a shortcut. The last request wins.
        searchPending = crossing && index == 1
        if (searchPending) return
        val snap = if (motion.moves && preview != null) Animatable(position - index) else null
        val prepare = motion.moves && !crossing && !pager.isScrollInProgress &&
            kotlin.math.abs(index - pager.currentPage) == 2
        crossing = crossing || prepare
        preview = if (snap == null) null else index.toFloat()
        if (snap != null) offset = snap
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                coroutineScope {
                    if (snap != null) launch {
                        snap.animateTo(0f, spring(.86f, Spring.StiffnessMediumLow))
                    }
                    // Allow both cover positions to be measured before timing the first frame.
                    if (prepare) withFrameNanos { }
                    if (motion.moves) pager.animateScrollToPage(index, animationSpec = tween(motion.duration(285)))
                    else pager.scrollToPage(index)
                }
            } finally {
                if (selection === coroutineContext[Job]) {
                    selection = null
                    crossing = false
                    if (searchPending && !dragging) select(1, scope, motion)
                    else if (offset === snap) preview = null
                }
            }
        }
        val previous = selection
        selection = next
        previous?.cancel()
        next.start()
    }
}

@Composable
internal fun LibraryPages(
    navigation: TabNavigation, visible: Boolean, model: LibraryModel, open: (DocumentRoute) -> Unit,
    download: (Int) -> Unit, settings: (String) -> Unit
) {
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val pager = navigation.pager
    val selected = pager.settledPage
    BackHandler(visible && selected != 0) { navigation.select(0, scope, motion) }
    LaunchedEffect(selected) { if (selected != 1) focus.clearFocus() }
    // A timer can fire during vertical scrolling. Only retain Search once it has been
    // opened, so a cold start or a return from the reader never builds the entire shelf.
    var keepSearch by remember { mutableStateOf(selected == 1) }
    LaunchedEffect(selected) { if (selected == 1) keepSearch = true }
    val transition = LocalBookTransition.current
    val covers = if (navigation.crossing) {
        val layer = rememberGraphicsLayer()
        remember { TabCovers(layer, selected) }
    } else null
    HorizontalPager(
        state = pager, modifier = Modifier.fillMaxSize().drawTabCover(covers, pager),
        userScrollEnabled = covers == null,
        flingBehavior = if (motion.moves) PagerDefaults.flingBehavior(pager)
            else PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(motion.duration(100))),
        beyondViewportPageCount = when {
            covers != null -> 2
            keepSearch -> 1
            else -> 0
        }
    ) { index ->
        if (covers != null && index == 1 && !keepSearch) return@HorizontalPager
        Box(Modifier.fillMaxSize().tabPage(index, covers, pager)) {
            CompositionLocalProvider(
                LocalTabPage provides covers?.pages?.get(index),
                LocalBookTransition provides transition.takeIf { selected == index && covers == null }
            ) {
                when (index) {
                    0 -> CatalogScreen(model, open, { navigation.select(1, scope, motion) }) { settings("") }
                    1 -> SearchScreen(model, open, { settings("") })
                    2 -> ShelfScreen(model, open, download, settings, active = visible && selected == 2)
                }
            }
        }
    }
}

internal fun tabPosition(x: Float, width: Int, count: Int, rtl: Boolean): Float {
    val fraction = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
    return ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, count - 1f)
}

internal fun highlightedTab(position: Float, crossing: Boolean, dragging: Boolean): Int {
    // The indicator travels over Search on a shortcut, but Search never becomes the active page.
    if (crossing && !dragging) return if (position < 1f) 0 else 2
    return position.roundToInt().coerceIn(homeTabs.indices)
}

@Composable
internal fun LibraryNavigation(navigation: TabNavigation) {
    val tabs = homeTabs
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val presses = remember { List(tabs.size) { MutableInteractionSource() } }
    val selected by remember(navigation) {
        derivedStateOf { highlightedTab(navigation.position, navigation.crossing, navigation.dragging) }
    }
    val lift = animateFloatAsState(if (motion.moves && navigation.dragging) 1.1f else 1f,
        tween(motion.duration(125)))
    val colors = MaterialTheme.colorScheme
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    Surface {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()
            .pointerInput(navigation, rtl, motion) {
                detectDragGestures(
                    orientationLock = Orientation.Horizontal,
                    onDragStart = { _, _, _ -> },
                    shouldAwaitTouchSlop = { true },
                    // Android may coalesce move events while composing the first page.
                    // Commit the release point, but animate from the last visible position.
                    onDragEnd = { up ->
                        navigation.release(tabPosition(up.position.x, size.width, tabs.size, rtl), scope, motion)
                    },
                    onDragCancel = { navigation.release(null, scope, motion) }
                ) { change, _ ->
                    navigation.drag(tabPosition(change.position.x, size.width, tabs.size, rtl), scope, motion)
                }
            }.drawBehind {
                val indicator = navigation.position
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
                val source = presses[index]
                val pressed by source.collectIsPressedAsState()
                val focused by source.collectIsFocusedAsState()
                val color = if (active) colors.onPrimaryContainer else if (pressed || focused) colors.primary
                    else colors.onSurfaceVariant
                val item = Modifier.weight(1f).selectable(active, interactionSource = source,
                    indication = null, role = Role.Tab) {
                    navigation.select(index, scope, motion)
                }
                val icon: @Composable () -> Unit = {
                    Box(Modifier.pressScale(source, .88f)) { GlyphIcon(glyph, color = color) }
                }
                val caption: @Composable () -> Unit = {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = color,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
                if (compact) Row(item.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    icon()
                    caption()
                } else Column(item.padding(top = 5.dp, bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) { icon() }
                    Spacer(Modifier.height(2.dp))
                    caption()
                }
            }
        }
    }
}
