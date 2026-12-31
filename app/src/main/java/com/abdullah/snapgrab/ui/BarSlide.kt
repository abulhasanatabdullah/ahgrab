package com.abdullah.snapgrab.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout

/**
 * A bar (the address bar, the tab bar) that tucks away over a page and comes back, without
 * the page below it being measured again on every frame of the movement.
 *
 * The room it takes up changes in one step, at once, when [visible] changes. Only its
 * drawing slides and fades, which costs the page nothing. [AnimatedVisibility]'s
 * `expandVertically` did the opposite: it changed the bar's height a little on every
 * frame, so the WebView below was resized, and its page laid out again, for the whole
 * animation, on every scroll that changed direction.
 *
 * [fromTop] says which edge the bar slides off: the top for an address bar, the bottom for
 * a tab bar.
 */
@Composable
fun BarSlide(
    visible: Boolean,
    fromTop: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // Read only where it is drawn, never in composition: the movement must not recompose.
    val shown = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = BAR_SLIDE_MS),
        label = "barSlide",
    )
    val target = rememberUpdatedState(visible)
    // Nothing to draw, or to touch, once it has gone.
    val composed by remember { derivedStateOf { target.value || shown.value > 0f } }
    Layout(
        content = { if (composed) content() },
        modifier = modifier,
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        val width = placeables.maxOfOrNull { it.width } ?: 0
        val height = placeables.maxOfOrNull { it.height } ?: 0
        // The room follows the target at once; only the picture lags behind.
        layout(width, if (target.value) height else 0) {
            val away = ((1f - shown.value) * height).toInt()
            placeables.forEach { placeable ->
                placeable.placeWithLayer(0, if (fromTop) -away else away) {
                    alpha = shown.value
                }
            }
        }
    }
}

private const val BAR_SLIDE_MS = 180
