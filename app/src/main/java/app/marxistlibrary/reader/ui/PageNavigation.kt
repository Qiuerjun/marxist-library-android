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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.marxistlibrary.reader.settings.Motion
import kotlin.math.abs

internal fun pageTransition(motion: Motion, back: Boolean, tracking: Boolean = false): ContentTransform {
    if (!motion.moves) {
        val spec = tween<Float>(motion.duration(100))
        return fadeIn(spec) togetherWith fadeOut(spec)
    }
    val direction = if (back) -1 else 1
    val duration = motion.duration(if (back) 220 else 260)
    val easing = if (tracking) LinearEasing else FastOutSlowInEasing
    val enter = slideInHorizontally(tween(duration, easing = easing)) {
        direction * if (back) it / 4 else it
    }
    val exit = slideOutHorizontally(tween(duration, easing = easing)) {
        -direction * if (!back) it / 4 else it
    }
    return enter togetherWith exit
}

internal fun finishBack(distance: Float, width: Float, velocity: Float, fling: Float): Boolean =
    distance >= width * .08f && velocity > -fling && (distance >= width * .32f || velocity >= fling)

// Use the same predictive transition and back stack as the system gesture.
private class PageBackInput : NavigationEventInput() {
    var coordinates: LayoutCoordinates? = null
    private var tracking = false

    fun start() {
        dispatchOnBackStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT))
        tracking = true
    }

    fun move(progress: Float) {
        dispatchOnBackProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = progress))
    }

    fun end(commit: Boolean) {
        if (!tracking) return
        tracking = false
        if (commit) dispatchOnBackCompleted() else dispatchOnBackCancelled()
    }
}

@Composable
internal fun Modifier.swipeBack(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return this
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val insets = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    val input = remember(dispatcher) { PageBackInput() }
    DisposableEffect(dispatcher, input) {
        dispatcher.addInput(input)
        onDispose {
            input.end(false)
            dispatcher.removeInput(input)
        }
    }
    return onPlaced { input.coordinates = it }.pointerInput(input, lifecycle, direction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (lifecycle.currentState != Lifecycle.State.RESUMED ||
                dispatcher.transitionState.value !is NavigationEventTransitionState.Idle ||
                down.position.x < insets.getLeft(this, direction) ||
                down.position.x >= size.width - insets.getRight(this, direction)) return@awaitEachGesture
            // This page itself moves during predictive back. Local deltas would subtract its
            // translation from the drag and could even reverse the measured release velocity.
            val coordinates = input.coordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
            val start = coordinates.localToWindow(down.position)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, start)
            val slop = viewConfiguration.touchSlop
            var tracking = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    if (!coordinates.isAttached) break
                    val position = coordinates.localToWindow(change.position)
                    val delta = position - start
                    tracker.addPosition(change.uptimeMillis, position)
                    if (!change.pressed) {
                        if (tracking) {
                            change.consume()
                            input.end(finishBack(delta.x, size.width.toFloat(), tracker.calculateVelocity().x, 850.dp.toPx()))
                        }
                        break
                    }
                    if (!tracking) {
                        if (delta.getDistance() <= slop) continue
                        if (delta.x <= abs(delta.y) * 1.45f ||
                            change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                        input.start()
                        tracking = true
                    }
                    change.consume()
                    input.move(((delta.x - slop) / size.width).coerceIn(0f, 1f))
                }
            } finally {
                input.end(false)
            }
        }
    }
}

// A one-line field can pass unused drag and fling distance to the pager at either end
// of its text. Leave vertical scrolling to the surrounding list.
private object HorizontalBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(available.x, 0f)
}

internal fun Modifier.horizontalControl(): Modifier = nestedScroll(HorizontalBoundary).pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var horizontal = false
        while (true) {
            val change = awaitPointerEvent().changes.singleOrNull() ?: break
            if (!change.pressed) break
            if (!horizontal) {
                val delta = change.position - down.position
                if (abs(delta.y) > viewConfiguration.touchSlop) break
                horizontal = abs(delta.x) > viewConfiguration.touchSlop
            }
            if (horizontal) change.consume()
        }
    }
}
