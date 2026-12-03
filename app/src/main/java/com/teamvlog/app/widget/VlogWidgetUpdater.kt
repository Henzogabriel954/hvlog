package com.teamvlog.app.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.glance.appwidget.updateAll
import com.teamvlog.app.core.contract.WidgetPeriod
import com.teamvlog.app.core.contract.WidgetSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

object VlogWidgetUpdater {
    suspend fun refresh(context: Context, snapshot: WidgetSnapshot) {
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            preferences(appContext).edit(commit = true) {
                putString(SnapshotKey, Json.encodeToString(WidgetSnapshot.serializer(), snapshot))
            }
        }
        VlogAppWidget().updateAll(appContext)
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
