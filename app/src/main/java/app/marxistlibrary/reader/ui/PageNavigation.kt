package app.marxistlibrary.reader.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import app.marxistlibrary.reader.settings.Motion

internal const val TAB_POSITION = "library.tab.position"

// Sibling tabs move together. A deeper page slides over its parent and uncovers it on return.
internal fun pageTransition(
    motion: Motion, back: Boolean, from: Int? = null, to: Int? = null, tracking: Boolean = false
): ContentTransform {
    if (!motion.moves) {
        val spec = tween<Float>(motion.duration(100))
        return fadeIn(spec) togetherWith fadeOut(spec)
    }
    val siblings = from != null && to != null && from != to
    val direction = if (siblings) to.compareTo(from) else if (back) -1 else 1
    val duration = motion.duration(if (siblings) 310 else if (back) 300 else 340)
    val easing = if (tracking) LinearEasing else FastOutSlowInEasing
    val enter = slideInHorizontally(tween(duration, easing = easing)) {
        direction * if (back && !siblings) it / 4 else it
    }
    val exit = slideOutHorizontally(tween(duration, easing = easing)) {
        -direction * if (!back && !siblings) it / 4 else it
    }
    return enter togetherWith exit
}
