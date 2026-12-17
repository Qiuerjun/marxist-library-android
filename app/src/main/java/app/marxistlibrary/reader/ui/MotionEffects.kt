package app.marxistlibrary.reader.ui

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import app.marxistlibrary.reader.settings.Motion

internal val LocalBookTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }

@Composable
internal fun Modifier.sharedCover(path: String): Modifier {
    val transition = LocalBookTransition.current ?: return this
    val motion = LocalMotion.current
    if (!motion.moves || path.isBlank()) return this
    return with(transition) {
        sharedElement(rememberSharedContentState("cover:$path"), LocalNavAnimatedContentScope.current,
            boundsTransform = { _, _ -> tween(motion.duration(265)) })
    }
}

@Composable
internal fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    if (!LocalMotion.current.moves) return this
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .985f else 1f, tween(if (pressed) 80 else 155))
    return graphicsLayer { scaleX = scale; scaleY = scale }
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
        else if (progress.value < 1f) progress.animateTo(1f, tween(motion.duration(260), easing = LinearOutSlowInEasing))
    }
    if (motion == Motion.OFF) return this
    return graphicsLayer {
        alpha = .65f + .35f * progress.value
        val remaining = if (motion.moves) 1f - progress.value else 0f
        translationX = direction * remaining * minOf(size.width * .16f, 72.dp.toPx())
        translationY = if (direction == 0) remaining * 9.dp.toPx() else 0f
    }
}
