package online.hcraft.hvlog.ui.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.hcraft.hvlog.core.contract.TwentyFourHourRing as RingData
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.TimestampAmber
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun TwentyFourHourRing(ring: RingData, modifier: Modifier = Modifier) {
    val occupiedHours = remember(ring.buckets) {
        ring.buckets.filter { it.clipCount > 0 }.map { it.hour }.toSet()
    }
    Box(modifier.size(208.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 6.dp.toPx()
            val radius = size.minDimension * 0.39f
            drawCircle(StudioBorder, radius - 11.dp.toPx(), style = Stroke(1.dp.toPx()))
            for (hour in 0 until 24) {
                val angle = -90f + hour * 15f
                drawArc(
                    color = if (hour in occupiedHours) TimestampAmber else StudioBorder,
                    startAngle = angle - 4f,
                    sweepAngle = 8f,
                    useCenter = false,
                    topLeft = center - Offset(radius, radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                if (hour % 6 == 0) {
                    val radians = Math.toRadians(angle.toDouble())
                    val tick = Offset(cos(radians).toFloat(), sin(radians).toFloat())
                    drawLine(
                        StudioMuted,
                        center + tick * (radius + 6.dp.toPx()),
                        center + tick * (radius + 10.dp.toPx()),
                        1.dp.toPx(),
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Hoje · ${ring.dateLabel}", style = MaterialTheme.typography.labelMedium, color = StudioMuted)
            Text(durationLabel(ring.totalDurationMs), style = CameraDigits.copy(fontSize = 27.sp, lineHeight = 33.sp))
            Text(clipCountLabel(ring.totalClips), style = MaterialTheme.typography.labelMedium, color = TimestampAmber)
        }
        Text("00", Modifier.align(Alignment.TopCenter), style = CameraDigits, color = StudioMuted)
        Text("06", Modifier.align(Alignment.CenterEnd), style = CameraDigits, color = StudioMuted)
        Text("12", Modifier.align(Alignment.BottomCenter), style = CameraDigits, color = StudioMuted)
        Text("18", Modifier.align(Alignment.CenterStart), style = CameraDigits, color = StudioMuted)
    }
}
