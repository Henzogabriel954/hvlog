package online.hcraft.hvlog.ui.editor

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import online.hcraft.hvlog.core.contract.RenderSegment
import online.hcraft.hvlog.core.contract.TimestampStyle

@Composable
internal fun TimestampOverlay(segment: RenderSegment, style: TimestampStyle) {
    if (style == TimestampStyle.HIDDEN || segment.timestampText.isEmpty()) return

    Canvas(Modifier.fillMaxSize()) {
        // Use the same height-relative placement, sizing and paint as the exported overlay.
        val centered = style == TimestampStyle.CENTER_CLEAN
        val pill = style == TimestampStyle.PILL_BADGE
        val centerY = size.height * if (centered) 0.42f else 0.88f
        val marginX = size.width * 0.05f
        val textSizePx = size.height * if (centered) 0.058f else 0.044f
        val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = textSizePx
            setShadowLayer(textSizePx * 0.08f, 0f, textSizePx * 0.06f, 0xA0000000.toInt())
        }
        val badgePaint = TextPaint(timePaint).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = textSizePx * 0.68f
        }
        val timeWidth = timePaint.measureText(segment.timestampText)
        val maxBadgeWidth = (size.width - 2 * marginX - timeWidth - 3 * textSizePx).coerceAtLeast(0f)
        val badge = TextUtils.ellipsize(
            segment.collaboratorBadge?.takeIf { it.isNotBlank() }?.let { "· $it" }.orEmpty(),
            badgePaint,
            maxBadgeWidth,
            TextUtils.TruncateAt.END,
        ).toString()
        val badgeGap = if (badge.isEmpty()) 0f else textSizePx * 0.38f
        val textWidth = timeWidth + badgeGap + badgePaint.measureText(badge)
        val baseline = centerY - (timePaint.ascent() + timePaint.descent()) / 2f
        var left = if (centered) (size.width - textWidth) / 2f else marginX

        drawIntoCanvas { canvas ->
            val frame = canvas.nativeCanvas
            if (pill) {
                val padding = textSizePx * 0.42f
                val radius = textSizePx * 0.77f
                val dotRadius = textSizePx * 0.12f
                val dotX = left + padding + dotRadius
                val textX = dotX + dotRadius + padding
                val shape = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x880B0B0D.toInt() }
                frame.drawRoundRect(
                    left, centerY - radius, textX + textWidth + padding, centerY + radius, radius, radius, shape,
                )
                shape.color = 0xFFFFBF53.toInt()
                frame.drawCircle(dotX, centerY, dotRadius, shape)
                left = textX
            }
            frame.drawText(segment.timestampText, left, baseline, timePaint)
            if (badge.isNotEmpty()) frame.drawText(badge, left + timeWidth + badgeGap, baseline, badgePaint)
        }
    }
}
