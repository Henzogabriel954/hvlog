package online.hcraft.hvlog.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings
import online.hcraft.hvlog.core.contract.TimestampStyle
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class TimestampBitmapOverlay(
    private val timestampText: String,
    private val collaboratorBadge: String?,
    style: TimestampStyle,
    outputWidth: Int,
    outputHeight: Int,
) : BitmapOverlay() {
    private val layout = timestampOverlayLayout(style, outputWidth, outputHeight)
    private val settings = OverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, layout.anchorY)
        .setAlphaScale(if (style == TimestampStyle.HIDDEN) 0f else 1f)
        .build()
    private var bitmap: Bitmap? = null

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        bitmap?.let { return it }
        return drawOverlay().also { bitmap = it }
    }

    override fun release() {
        try {
            super.release()
        } finally {
            bitmap?.recycle()
            bitmap = null
        }
    }

    private fun drawOverlay(): Bitmap {
        val image = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        if (timestampText.isEmpty()) return image

        val canvas = Canvas(image)
        val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = layout.textSize
            setShadowLayer(textSize * 0.08f, 0f, textSize * 0.06f, 0xA0000000.toInt())
        }
        val badgePaint = TextPaint(timePaint).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = layout.textSize * 0.68f
        }
        val timeWidth = timePaint.measureText(timestampText)
        val maxBadgeWidth = (layout.width - 2 * layout.marginX - timeWidth - 3 * layout.textSize)
            .coerceAtLeast(0f)
        val badge = TextUtils.ellipsize(
            collaboratorBadge?.takeIf { it.isNotBlank() }?.let { "· $it" }.orEmpty(),
            badgePaint, maxBadgeWidth, TextUtils.TruncateAt.END,
        ).toString()
        val badgeGap = if (badge.isEmpty()) 0f else layout.textSize * 0.38f
        val textWidth = timeWidth + badgeGap + badgePaint.measureText(badge)
        val centerY = layout.height / 2f
        val baseline = centerY - (timePaint.ascent() + timePaint.descent()) / 2f
        var left = if (layout.centered) (layout.width - textWidth) / 2f else layout.marginX

        if (layout.pill) {
            val padding = layout.textSize * 0.42f
            val radius = layout.textSize * 0.77f
            val dotRadius = layout.textSize * 0.12f
            val dotX = left + padding + dotRadius
            val textX = dotX + dotRadius + padding
            val shape = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x880B0B0D.toInt() }
            canvas.drawRoundRect(
                left, centerY - radius, textX + textWidth + padding, centerY + radius, radius, radius, shape,
            )
            shape.color = 0xFFFFBF53.toInt()
            canvas.drawCircle(dotX, centerY, dotRadius, shape)
            left = textX
        }

        canvas.drawText(timestampText, left, baseline, timePaint)
        if (badge.isNotEmpty()) canvas.drawText(badge, left + timeWidth + badgeGap, baseline, badgePaint)
        return image
    }
}

internal data class TimestampOverlayLayout(
    val width: Int,
    val height: Int,
    val anchorY: Float,
    val marginX: Float,
    val textSize: Float,
    val centered: Boolean,
    val pill: Boolean,
)

internal fun timestampOverlayLayout(style: TimestampStyle, width: Int, height: Int): TimestampOverlayLayout {
    require(width > 0 && height > 0)
    val centered = style == TimestampStyle.CENTER_CLEAN
    val stripHeight = (height * 0.17f).roundToInt().coerceAtLeast(1)
    val verticalCenter = if (centered) 0.42f else 0.88f
    return TimestampOverlayLayout(
        width = width,
        height = stripHeight,
        anchorY = 1f - 2f * verticalCenter,
        marginX = width * 0.05f,
        textSize = height * if (centered) 0.058f else 0.044f,
        centered = centered,
        pill = style == TimestampStyle.PILL_BADGE,
    )
}
