package com.teamvlog.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.teamvlog.app.MainActivity
import com.teamvlog.app.R
import com.teamvlog.app.core.contract.TeamVlogActions
import com.teamvlog.app.core.contract.WidgetPeriod
import com.teamvlog.app.core.contract.WidgetSnapshot
import com.teamvlog.app.ui.common.clipCountLabel
import com.teamvlog.app.ui.common.durationLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VlogAppWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = withContext(Dispatchers.IO) {
            val snapshot = VlogWidgetUpdater.read(context)
            snapshot to loadThumbnail(snapshot.latestThumbnailPath)
        }
        provideContent {
            val data by produceState(initial, context) {
                VlogWidgetUpdater.snapshots(context).collect { snapshot ->
                    val image = if (snapshot.latestThumbnailPath == value.first.latestThumbnailPath) {
                        value.second
                    } else {
                        withContext(Dispatchers.IO) { loadThumbnail(snapshot.latestThumbnailPath) }
                    }
                    value = snapshot to image
                }
            }
            WidgetContent(data.first, data.second)
        }
    }
}

@Composable
private fun WidgetContent(snapshot: WidgetSnapshot, thumbnail: Bitmap?) {
    val context = LocalContext.current
    val quickRecord = actionStartActivity(
        Intent(context, MainActivity::class.java).apply {
            action = TeamVlogActions.ACTION_QUICK_RECORD
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
    )
    val label = when (snapshot.periodKind) {
        WidgetPeriod.HOURS_24 -> "Hoje · 24h"
        WidgetPeriod.HOURS_48 -> "Últimas 48h"
        WidgetPeriod.MONTH -> "Mês"
    }

    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().background(ImageProvider(R.drawable.widget_preview_bg))
            .cornerRadius(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail != null) {
            Image(
                provider = ImageProvider(thumbnail),
                contentDescription = null,
                modifier = GlanceModifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(GlanceModifier.fillMaxSize().background(Color(0xB30B0B0D))) {}
        }
        Box(GlanceModifier.fillMaxSize().padding(9.dp), contentAlignment = Alignment.TopCenter) {
            Text(
                label, maxLines = 1,
                style = TextStyle(color = ColorProvider(Color(0xFFF4F4F6)), fontSize = 12.sp, fontWeight = FontWeight.Medium),
            )
        }
        Box(
            GlanceModifier.size(48.dp).background(ImageProvider(R.drawable.widget_camera_button))
                .clickable(quickRecord),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                ImageProvider(R.drawable.ic_camera_widget),
                contentDescription = context.getString(R.string.widget_quick_record),
                modifier = GlanceModifier.size(24.dp),
            )
        }
        Box(GlanceModifier.fillMaxSize().padding(9.dp), contentAlignment = Alignment.BottomCenter) {
            Text(
                "${clipCountLabel(snapshot.clipCount)} · ${durationLabel(snapshot.totalDurationMs)}",
                maxLines = 1,
                style = TextStyle(color = ColorProvider(Color(0xFFF5A623)), fontSize = 12.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

private fun loadThumbnail(path: String?): Bitmap? {
    if (path.isNullOrBlank()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize.coerceAtLeast(1) > 420) {
            inSampleSize = inSampleSize.coerceAtLeast(1) * 2
        }
    }
    return BitmapFactory.decodeFile(path, options)
}
