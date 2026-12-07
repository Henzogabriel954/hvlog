package online.hcraft.hvlog.ui.common

import android.os.Build
import android.view.RoundedCorner
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import online.hcraft.hvlog.ui.theme.StudioMotion

private val GESTURE = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private val LEAVE = CubicBezierEasing(0.3f, 0f, 1f, 1f)

/**
 * Holds predictive-back gesture progress, exit animation progress, edge direction, and vertical drift.
 */
@Stable
internal class BackSwipe(val cornerPx: Float) {
    val progress = Animatable(0f)
    val exit = Animatable(0f)
    var fromLeft by mutableStateOf(true)
    var dy by mutableFloatStateOf(0f)

    internal val eased: Float
        get() = GESTURE.transform(progress.value)
}

/**
 * Registers an Android 14+ predictive-back handler and returns a [BackSwipe] driver for modifiers.
 */
@Composable
internal fun rememberBackSwipe(
    enabled: Boolean = true,
    closes: Boolean = true,
    slideOff: Boolean = true,
    resetKey: Any? = Unit,
    onBack: () -> Unit,
): BackSwipe {
    val view = LocalView.current
    val density = LocalDensity.current
    val fallbackCornerPx = with(density) { 28.dp.toPx() }
    val cornerPx = remember(view, fallbackCornerPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            topLeftCornerRadiusPx(view, fallbackCornerPx)
        } else {
            fallbackCornerPx
        }
    }

    val swipe = remember(cornerPx) { BackSwipe(cornerPx) }
    val currentOnBack by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()

    LaunchedEffect(resetKey) {
        swipe.exit.snapTo(0f)
        swipe.progress.snapTo(0f)
        swipe.dy = 0f
    }

    PredictiveBackHandler(enabled = enabled) { events ->
        var startY = Float.NaN
        try {
            events.collect { event ->
                if (startY.isNaN()) {
                    startY = event.touchY
                }
                swipe.fromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                swipe.dy = (event.touchY - startY) * 0.12f
                swipe.progress.snapTo(event.progress)
            }
            if (slideOff && closes) {
                swipe.exit.animateTo(1f, tween(durationMillis = 200, easing = LEAVE))
            }
            currentOnBack()
        } catch (e: CancellationException) {
            // PredictiveBackHandler cancels this job when the user aborts the swipe;
            // launch the spring reset on the composition scope so it isn't immediately cancelled.
            scope.launch {
                swipe.dy = 0f
                swipe.progress.animateTo(0f, StudioMotion.spatialDefault())
            }
            throw e
        }
    }

    return swipe
}

@RequiresApi(Build.VERSION_CODES.S)
private fun topLeftCornerRadiusPx(view: android.view.View, fallback: Float): Float =
    view.rootWindowInsets
        ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
        ?.radius
        ?.toFloat()
        ?.takeIf { it > 0f }
        ?: fallback

/**
 * Applies full-screen predictive-back scaling, corner rounding, dim backdrop, and exit fade.
 */
internal fun Modifier.backSwipePage(swipe: BackSwipe): Modifier =
    drawBehind {
        val dimAlpha = (0.25f * swipe.eased * (1f - swipe.exit.value)).coerceIn(0f, 1f)
        if (dimAlpha > 0f) {
            drawRect(Color.Black.copy(alpha = dimAlpha))
        }
    }.graphicsLayer {
        val p = swipe.eased
        val e = swipe.exit.value
        val scale = 1f - 0.10f * p
        scaleX = scale
        scaleY = scale
        val gapPx = 8.dp.toPx()
        val maxShift = (size.width * (1f - scale) / 2f - gapPx).coerceAtLeast(0f)
        val direction = if (swipe.fromLeft) 1f else -1f
        translationX = direction * (maxShift + e * size.width * 0.25f)
        translationY = swipe.dy.coerceIn(-48.dp.toPx(), 48.dp.toPx())
        shape = RoundedCornerShape(swipe.cornerPx * p)
        clip = true
        alpha = (1f - e).coerceIn(0f, 1f)
    }

/**
 * Applies bottom-anchored predictive-back shrink transformation for modal sheets.
 */
internal fun Modifier.backSwipeSheet(swipe: BackSwipe): Modifier =
    graphicsLayer {
        val p = swipe.eased
        if (p > 0f && size.width > 0f && size.height > 0f) {
            val targetScaleX = ((size.width - 48.dp.toPx()) / size.width).coerceIn(0.8f, 1f)
            val targetScaleY = ((size.height - 24.dp.toPx()) / size.height).coerceIn(0.8f, 1f)
            scaleX = 1f - (1f - targetScaleX) * p
            scaleY = 1f - (1f - targetScaleY) * p
            transformOrigin = TransformOrigin(0.5f, 1f)
        }
    }
