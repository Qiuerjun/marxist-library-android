package app.marxistlibrary.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.border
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
import androidx.compose.ui.focus.focusProperties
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
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// The moving indicator already shows selection. Keep touch feedback on the label
// instead of drawing a rectangular ripple over the rounded track.
@Composable
internal fun Modifier.tabChoice(active: Boolean, role: Role, choose: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ring = if (focused) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium)
        else Modifier
    return then(ring).pressScale(source, .94f)
        .selectable(active, interactionSource = source, indication = null, role = role, onClick = choose)
}

// Wrap as a group instead of cutting off the last category on narrow phones.
@Composable
internal fun LibraryTabs(labels: List<String>, selected: String, choose: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val font = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() }
        val width = maxOf(48.dp, font * labels.maxOf { it.length } + 6.dp)
        val columns = when {
            width * labels.size <= maxWidth -> labels.size
            width * ((labels.size + 1) / 2) <= maxWidth -> (labels.size + 1) / 2
            else -> (maxWidth / width).toInt().coerceAtLeast(1)
        }
        val motion = LocalMotion.current
        val position by animateFloatAsState(labels.indexOf(selected).coerceAtLeast(0).toFloat(),
            tween(if (motion.moves && columns == labels.size) motion.duration(165) else 0))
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
                        Column(Modifier.weight(1f).tabChoice(active, Role.Tab) { choose(label) }
                            .heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text(label, color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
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

    fun select(index: Int, scope: CoroutineScope, motion: Motion, onSettled: (() -> Unit)? = null) {
        // A new request for Search must restore its layout before retargeting the running pager.
        if (index == 1) crossing = false
        if (selection == null && preview == null && !pager.isScrollInProgress && pager.settledPage == index) return
        val snap = if (motion.moves && preview != null) Animatable(position - index) else null
        val travel = tween<Float>(motion.duration(240))
        val prepare = motion.moves && !crossing && !pager.isScrollInProgress &&
            kotlin.math.abs(index - pager.currentPage) == 2
        crossing = crossing || prepare
        preview = if (snap == null) null else index.toFloat()
        if (snap != null) offset = snap
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                coroutineScope {
                    if (snap != null) launch {
                        snap.animateTo(0f, travel)
                    }
                    // Allow both cover positions to be measured before timing the first frame.
                    if (prepare) withFrameNanos { }
                    if (motion.moves) pager.animateScrollToPage(index, animationSpec = travel)
                    else pager.scrollToPage(index)
                }
                if (pager.settledPage == index) onSettled?.invoke()
            } finally {
                if (selection === coroutineContext[Job]) {
                    selection = null
                    crossing = false
                    if (!dragging && offset === snap) preview = null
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
    var editQuery by remember { mutableStateOf(false) }
    // Keep only pages the reader has reached. A timer or always preloading both neighbours
    // would put the search field and shelf queries on the home screen's first frame.
    var visited by remember(pager) { mutableStateOf(setOf(selected)) }
    LaunchedEffect(selected) {
        if (selected !in visited) visited = visited + selected
        if (selected != 1) {
            editQuery = false
            focus.clearFocus()
        }
    }
    val transition = LocalBookTransition.current
    // Resolve the shared book once, before either pager endpoint can draw a temporary authorless cover.
    val history by model.recent.collectAsStateWithLifecycle()
    val featured = history?.firstOrNull()?.let { rememberResumeInfo(model, it) }
    val recent = remember(history, featured) { RecentBooks(history, featured) }
    val covers = if (navigation.crossing) {
        val layer = rememberGraphicsLayer()
        remember { TabCovers(layer, selected) }
    } else null
    HorizontalPager(
        state = pager, modifier = Modifier.fillMaxSize().drawTabCover(covers, pager),
        userScrollEnabled = covers == null,
        flingBehavior = if (motion.moves) PagerDefaults.flingBehavior(pager)
            else PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(motion.duration(100))),
        beyondViewportPageCount = if (covers != null || visited.size > 1 || selected !in visited) homeTabs.lastIndex else 0
    ) { index ->
        if (index !in visited && index != selected) {
            // A shortcut needs both endpoints, never the unvisited page in the middle.
            // On an ordinary swipe, compose the incoming page as it enters the viewport.
            if (covers != null) {
                if (index == 1) return@HorizontalPager
            } else {
                val incoming by remember(pager, index) {
                    derivedStateOf {
                        pager.targetPage == index ||
                            kotlin.math.abs(pager.currentPage + pager.currentPageOffsetFraction - index) < 1f
                    }
                }
                if (!incoming) return@HorizontalPager
            }
        }
        // Hardware typing in a sheet can switch the host to keyboard mode. Focusing
        // the first button of a retained page would scroll it back into view.
        Box(Modifier.fillMaxSize().tabPage(index, covers, pager).focusProperties {
            if (index != selected) canFocus = false
        }) {
            CompositionLocalProvider(
                LocalTabPage provides covers?.pages?.get(index),
                LocalBookTransition provides transition.takeIf { selected == index && covers == null }
            ) {
                when (index) {
                    0 -> CatalogScreen(model, recent, open, { navigation.select(1, scope, motion) { editQuery = true } }) { settings("") }
                    1 -> SearchScreen(model, open, { settings("") },
                        editQuery = visible && selected == 1 && editQuery, onEditing = { editQuery = false })
                    2 -> ShelfScreen(model, recent, open, download, settings, active = visible && selected == 2) {
                        navigation.select(0, scope, motion)
                    }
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

internal fun tabEmphasis(index: Int, position: Float, shortcut: Boolean): Float {
    if (shortcut && index == 1) return 0f
    val span = if (shortcut) 2f else 1f
    return (1f - kotlin.math.abs(position - index) / span).coerceIn(0f, 1f)
}

internal fun tabStretch(position: Float, shortcut: Boolean): Float {
    val units = position / if (shortcut) 2f else 1f
    val phase = units - kotlin.math.floor(units)
    return 4f * phase * (1f - phase)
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
                // Widen in transit and settle exactly on each icon, even when a drag reverses.
                val extension = if (motion.moves) tabStretch(indicator, navigation.crossing && !navigation.dragging) else 0f
                val half = minOf(((if (compact) 62.dp else 29.dp) + 10.dp * extension).toPx() * lift.value, width * .46f)
                val baseline = if (compact) size.height / 2 else 22.dp.toPx()
                val radius = (baseline - 7.dp.toPx()) * lift.value
                drawRoundRect(colors.primaryContainer, Offset(center - half, baseline - radius),
                    Size(half * 2, radius * 2), CornerRadius(radius))
            }) {
            tabs.forEachIndexed { index, (label, glyph) ->
                val active = selected == index
                val source = presses[index]
                val pressed by source.collectIsPressedAsState()
                val focused by source.collectIsFocusedAsState()
                // Read the pager offset during drawing, without recomposing or measuring text on every frame.
                val idle = colors.onSurfaceVariant
                val chosen = colors.onPrimaryContainer
                val touch = colors.primary
                val tint = ColorProducer {
                    val fraction = tabEmphasis(index, navigation.position, navigation.crossing && !navigation.dragging)
                    val base = if (pressed || focused) touch else idle
                    when (fraction) {
                        0f -> base
                        1f -> chosen
                        else -> lerp(base, chosen, fraction)
                    }
                }
                val item = Modifier.weight(1f).selectable(active, interactionSource = source,
                    indication = null, role = Role.Tab) {
                    navigation.select(index, scope, motion)
                }
                val icon: @Composable () -> Unit = {
                    val press by animateFloatAsState(if (pressed && motion.moves) .9f else 1f,
                        tween(if (pressed) 70 else 125))
                    Box(Modifier.graphicsLayer {
                        if (motion.moves) {
                            val amount = tabEmphasis(index, navigation.position, navigation.crossing && !navigation.dragging)
                            scaleX = (.92f + amount * .08f) * press
                            scaleY = scaleX
                            translationY = if (compact) 0f else (1f - amount) * 1.dp.toPx()
                        }
                    }) { GlyphIcon(glyph, tint = tint) }
                }
                val caption: @Composable () -> Unit = {
                    BasicText(label, color = tint, style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium))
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
