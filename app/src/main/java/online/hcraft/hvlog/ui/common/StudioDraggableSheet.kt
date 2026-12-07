package online.hcraft.hvlog.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel

private val SheetCornerRadius = 24.dp
private val DismissDistanceThreshold = 40.dp
private val DismissVelocityThreshold = 300.dp

/**
 * Custom draggable bottom sheet with Studio spring physics, nested scroll integration,
 * predictive back shrinkage, and non-blocking scrim dismissal.
 */
@Composable
internal fun StudioDraggableSheet(
    enabled: Boolean = true,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val dismissDistancePx = with(density) { DismissDistanceThreshold.toPx() }
    val dismissVelocityPx = with(density) { DismissVelocityThreshold.toPx() }

    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    var currentOffset by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var activeAnimation by remember { mutableStateOf<Job?>(null) }
    var sheetHeight by remember { mutableFloatStateOf(0f) }
    var isClosing by remember { mutableStateOf(false) }

    fun close(initialVelocity: Float = 0f) {
        if (!enabled || isClosing) return
        activeAnimation?.cancel()
        isClosing = true
        scope.launch {
            if (sheetHeight > 0f) {
                val start = currentOffset.coerceIn(0f, sheetHeight)
                if (start < sheetHeight) {
                    animate(
                        initialValue = start,
                        targetValue = sheetHeight,
                        initialVelocity = initialVelocity,
                        animationSpec = StudioMotion.spatialFast(),
                    ) { value, _ -> currentOffset = value }
                }
            }
            currentOnDismiss()
        }
    }

    fun dragBy(deltaY: Float): Float {
        if (!enabled || isClosing || sheetHeight <= 0f) return 0f
        activeAnimation?.cancel()
        val current = currentOffset.coerceAtMost(sheetHeight)
        val next = (current + deltaY).coerceIn(0f, sheetHeight)
        val consumed = next - current
        currentOffset = next
        return consumed
    }

    fun settle(velocityY: Float) {
        if (!enabled || isClosing) return
        val current = currentOffset.coerceIn(0f, sheetHeight)
        if (current <= 0f) return
        val flickDown = velocityY > dismissVelocityPx
        val flickUp = velocityY < -dismissVelocityPx
        if (!flickUp && (current > dismissDistancePx || flickDown)) {
            close(initialVelocity = velocityY)
        } else {
            activeAnimation?.cancel()
            activeAnimation = scope.launch {
                animate(
                    initialValue = current,
                    targetValue = 0f,
                    initialVelocity = velocityY,
                    animationSpec = StudioMotion.spatialDefault(),
                ) { value, _ -> currentOffset = value }
            }
        }
    }

    LaunchedEffect(Unit) {
        val measuredHeight = snapshotFlow { sheetHeight }.first { it > 0f }
        currentOffset = measuredHeight
        val enterJob = launch {
            animate(
                initialValue = measuredHeight,
                targetValue = 0f,
                animationSpec = StudioMotion.spatialDefault(),
            ) { value, _ -> currentOffset = value }
        }
        activeAnimation = enterJob
        enterJob.join()
    }

    val nestedConnection = remember(enabled, isClosing) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && currentOffset > 0f) {
                    return Offset(0f, dragBy(available.y))
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    return Offset(0f, dragBy(available.y))
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!enabled || isClosing) return Velocity.Zero
                if (currentOffset > 0f) {
                    settle(available.y)
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val back = rememberBackSwipe(
        enabled = enabled && !isClosing,
        slideOff = false,
        onBack = { close() },
    )
    // Intercept back even while the sheet is busy/closing so underlying routes cannot pop beneath it.
    BackHandler(enabled = !enabled || isClosing) {}

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (sheetHeight > 0f && currentOffset < Float.MAX_VALUE) {
                        (1f - (currentOffset / sheetHeight)).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
                .background(Color.Black.copy(alpha = 0.45f))
                .pointerInput(Unit) {
                    detectTapGestures {
                        if (enabled && !isClosing) close()
                    }
                },
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.height > 0) {
                            sheetHeight = size.height.toFloat()
                        }
                    }
                    .nestedScroll(nestedConnection)
                    .graphicsLayer {
                        translationY = if (sheetHeight > 0f) {
                            currentOffset.coerceAtMost(sheetHeight)
                        } else {
                            // Keep off-screen before the initial layout pass completes.
                            10_000f
                        }
                    }
                    .backSwipeSheet(back)
                    .pointerInput(isClosing) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (isClosing) {
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(topStart = SheetCornerRadius, topEnd = SheetCornerRadius),
                color = StudioPanel,
                border = BorderStroke(1.dp, StudioBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                enabled = enabled && !isClosing,
                                state = rememberDraggableState { delta -> dragBy(delta) },
                                onDragStopped = { velocity -> settle(velocity) },
                            )
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 32.dp, height = 4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(StudioMuted.copy(alpha = 0.5f)),
                        )
                    }
                    content()
                }
            }
        }
    }
}
