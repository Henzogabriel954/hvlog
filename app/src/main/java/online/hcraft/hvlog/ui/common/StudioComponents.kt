package online.hcraft.hvlog.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import java.io.File

/**
 * Remembers an interaction source and animated press-scale [State] driven by [StudioMotion.spatialFast].
 * Pass the returned [State] to [Modifier.studioPressScale] so reading happens only in draw/layer phase.
 */
@Composable
internal fun rememberPressScaleState(
    pressedScale: Float = 0.96f,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
): Pair<MutableInteractionSource, State<Float>> {
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = StudioMotion.spatialFast(),
        label = "Escala de toque",
    )
    return interactionSource to scaleState
}

/**
 * Applies a pre-animated press scale [State] inside [graphicsLayer] without triggering recomposition.
 */
internal fun Modifier.studioPressScale(scaleState: State<Float>): Modifier =
    graphicsLayer {
        val s = scaleState.value
        scaleX = s
        scaleY = s
    }

/**
 * Applies tactile press-scale spring animation using either the provided or a remembered [MutableInteractionSource].
 */
internal fun Modifier.studioPressScale(
    pressedScale: Float = 0.96f,
    interactionSource: MutableInteractionSource? = null,
    enabled: Boolean = true,
): Modifier = composed {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val (_, scaleState) = rememberPressScaleState(
        pressedScale = pressedScale,
        enabled = enabled,
        interactionSource = source,
    )
    studioPressScale(scaleState)
}

@Composable
internal fun StudioHeader(
    onBack: () -> Unit,
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        actions()
    }
}

@Composable
internal fun StudioPill(
    text: String,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        color = StudioPanel,
        contentColor = color,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, StudioBorder),
    ) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = style)
    }
}

@Composable
internal fun <T> ChipRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option)) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = StudioPanel,
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            )
        }
    }
}

@Composable
internal fun ClipThumbnail(path: String?, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(StudioBorder), Alignment.Center) {
        Icon(Icons.Filled.Videocam, contentDescription = null, Modifier.size(20.dp), tint = StudioMuted)
        if (!path.isNullOrBlank()) {
            val context = LocalContext.current
            val request = remember(context, path) {
                ImageRequest.Builder(context)
                    .data(if (path.startsWith('/')) File(path) else path)
                    .size(480, 270)
                    .crossfade(120)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun CyclePillButton(
    text: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val (interactionSource, pressScaleState) = rememberPressScaleState(enabled = enabled)
    val borderColor by animateColorAsState(
        targetValue = if (accent && enabled) TimestampAmber.copy(alpha = 0.65f) else StudioBorder,
        animationSpec = StudioMotion.effectsFast(),
        label = "Borda da pílula",
    )
    val contentColor by animateColorAsState(
        targetValue = if (accent) TimestampAmber else MaterialTheme.colorScheme.onSurface,
        animationSpec = StudioMotion.effectsFast(),
        label = "Cor da pílula",
    )
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .studioPressScale(pressScaleState)
            .semantics { this.contentDescription = contentDescription },
        color = StudioPanel,
        contentColor = contentColor,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, borderColor),
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (slideInVertically(StudioMotion.spatialFast()) { it / 2 } + fadeIn(StudioMotion.effectsFast()))
                    .togetherWith(slideOutVertically(StudioMotion.spatialFast()) { -it / 2 } + fadeOut(StudioMotion.effectsFast()))
            },
            label = "Rótulo da pílula",
        ) { currentText ->
            Text(
                text = currentText,
                modifier = Modifier.widthIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                style = CameraDigits,
                textAlign = TextAlign.Center,
            )
        }
    }
}
