package app.marxistlibrary.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import app.marxistlibrary.reader.settings.Motion

internal val LocalBookTransition = compositionLocalOf<SharedTransitionScope?> { null }

@Composable
internal fun Modifier.sharedCover(path: String): Modifier {
    LocalTabPage.current?.let { page -> return with(page) { tabCover(path) } }
    return sharedArtwork("cover", path)
}

@Composable
internal fun Modifier.sharedPortrait(path: String): Modifier = sharedArtwork("portrait", path)

@Composable
private fun Modifier.sharedArtwork(kind: String, path: String): Modifier {
    val transition = LocalBookTransition.current ?: return this
    val motion = LocalMotion.current
    if (!motion.moves || path.isBlank()) return this
    return with(transition) {
        sharedElement(rememberSharedContentState("$kind:$path"), LocalNavAnimatedContentScope.current,
            boundsTransform = { _, _ -> tween(motion.duration(245)) })
    }
}

@Composable
internal fun Modifier.pressScale(source: MutableInteractionSource, down: Float = .985f): Modifier {
    if (!LocalMotion.current.moves) return this
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) down else 1f, tween(if (pressed) 70 else 125))
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySheet(
    onDismissRequest: () -> Unit, expanded: Boolean = false,
    onNavigateUp: (() -> Unit)? = null,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = expanded)
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = state,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        BackHandler(enabled = onNavigateUp != null) { onNavigateUp?.invoke() }
        content {
            if (!motion.moves) onDismissRequest() else scope.launch {
                state.hide()
                if (!state.isVisible) onDismissRequest()
            }
        }
    }
}

// A sheet stays attached while navigating its short forms. An empty key is the
// parent. Animate its height as well, so a short child doesn't jump to the bottom.
@Composable
internal fun PanelPages(
    page: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.(String) -> Unit
) {
    val motion = LocalMotion.current
    AnimatedContent(page, modifier, label = "Panel navigation", transitionSpec = {
        val sign = if (targetState.isEmpty()) -1 else 1
        val duration = motion.duration(250)
        val enter = fadeIn(tween(motion.duration(180), delayMillis = motion.duration(25)))
        val exit = fadeOut(tween(motion.duration(135)))
        if (motion.moves) {
            val incoming = enter + slideInHorizontally(tween(duration)) { sign * it / 5 }
            val outgoing = exit + slideOutHorizontally(tween(motion.duration(165))) { -sign * it / 9 }
            (incoming togetherWith outgoing).using(SizeTransform { _, _ -> tween(duration) })
        } else {
            (fadeIn(tween(motion.duration(100))) togetherWith exit).using(null)
        }
    }) { shown ->
        // Outgoing controls are visual only. Never dispatch a second submit on rapid taps.
        val inactive = if (shown == page) Modifier else Modifier.clearAndSetSemantics { }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        .changes.forEach { it.consume() }
                }
            }
        Column(Modifier.fillMaxWidth().then(inactive)) { content(shown) }
    }
}

// Keep the active list and its saved position. Crossfading two lazy lists also duplicates live queries.
@Composable
internal fun Modifier.reveal(key: Any?, direction: Int = 0): Modifier {
    val motion = LocalMotion.current
    var shown by remember { mutableStateOf(false) }
    // Start at the intended opacity on the very first draw, including interrupted changes.
    val progress = remember(key) { Animatable(if (shown) 0f else 1f) }
    LaunchedEffect(progress, motion) {
        shown = true
        if (motion == Motion.OFF) progress.snapTo(1f)
        else if (progress.value < 1f) progress.animateTo(1f, tween(motion.duration(165), easing = LinearOutSlowInEasing))
    }
    if (motion == Motion.OFF) return this
    return graphicsLayer {
        alpha = .78f + .22f * progress.value
        val remaining = if (motion.moves) 1f - progress.value else 0f
        translationX = direction * remaining * minOf(size.width * .065f, 24.dp.toPx())
        translationY = if (direction == 0) remaining * 5.dp.toPx() else 0f
    }
}
