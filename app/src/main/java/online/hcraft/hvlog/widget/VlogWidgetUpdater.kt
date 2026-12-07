package online.hcraft.hvlog.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.glance.appwidget.updateAll
import online.hcraft.hvlog.TeamVlogApp
import online.hcraft.hvlog.core.contract.WidgetPeriod
import online.hcraft.hvlog.core.contract.WidgetSnapshot
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

object VlogWidgetUpdater {
    @Volatile
    var snapshotProvider: (suspend () -> WidgetSnapshot?)? = null

    suspend fun refresh(context: Context, snapshot: WidgetSnapshot) {
        persist(context.applicationContext, snapshot)
        VlogAppWidget().updateAll(context.applicationContext)
    }

    internal suspend fun load(context: Context): WidgetSnapshot {
        val fresh = try {
            val provider = snapshotProvider
            if (provider != null) {
                provider()
            } else {
                // The widget may start an application process before an activity has opened.
                val app = context.applicationContext as? TeamVlogApp
                val now = ZonedDateTime.now()
                app?.dependencies?.repository
                    ?.getWidgetSnapshot(now.toInstant().toEpochMilli(), now.offset.totalSeconds)
                    ?.getOrNull()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (fresh != null) {
            persist(context, fresh)
            return fresh
        }
        return read(context)
    }

    private suspend fun persist(context: Context, snapshot: WidgetSnapshot) {
        withContext(Dispatchers.IO) {
            preferences(context).edit(commit = true) {
                putString(SnapshotKey, Json.encodeToString(WidgetSnapshot.serializer(), snapshot))
            }
        }
    }

    internal fun snapshots(context: Context) = callbackFlow {
        val preferences = preferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SnapshotKey) trySend(read(context))
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(read(context))
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    internal fun read(context: Context): WidgetSnapshot {
        val stored = preferences(context).getString(SnapshotKey, null)
        return stored?.let {
            runCatching { Json.decodeFromString(WidgetSnapshot.serializer(), it) }.getOrNull()
        } ?: WidgetSnapshot(WidgetPeriod.HOURS_48, "Últimas 48h", 0, 0L)
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences("teamvlog_widget", Context.MODE_PRIVATE)

    private const val SnapshotKey = "snapshot"
}
