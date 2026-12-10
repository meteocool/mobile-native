package com.meteocool.mobile.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import kotlinx.coroutines.CancellationException

private val RELOAD = longPreferencesKey("reload")

/**
 * A Glance widget that draws data it [load]s. Glance runs `provideGlance` once per session,
 * and `update()` on a running session only recomposes it, so a refresh would keep showing
 * the old data. [reload] bumps a counter in the widget's state instead, and the running
 * session loads anew when it changes.
 */
abstract class ReloadingWidget<T> : GlanceAppWidget() {
    protected abstract suspend fun load(context: Context, id: GlanceId): T

    /** [loading] is true while a [reload] asked for is still on its way; [data] is then the previous load. */
    @Composable
    protected abstract fun Content(data: T, loading: Boolean)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val loadedAt = getAppWidgetState<Preferences>(context, PreferencesGlanceStateDefinition, id)[RELOAD] ?: 0L
        val initial = load(context, id)
        provideContent {
            val reload = currentState(RELOAD) ?: 0L
            var loaded by remember { mutableStateOf(loadedAt to initial) }
            LaunchedEffect(reload) {
                if (reload == loaded.first) return@LaunchedEffect
                // A failed load keeps what is shown, and is done: not "loading" until the next reload.
                val data = try {
                    load(context, id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    loaded.second
                }
                loaded = reload to data
            }
            Content(loaded.second, loading = reload != loaded.first)
        }
    }

    /** Loads the widget [id] again and redraws it, whether or not its session is running. */
    suspend fun reload(context: Context, id: GlanceId) {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply { this[RELOAD] = (this[RELOAD] ?: 0L) + 1 }
        }
        update(context, id)
    }

    /** [reload] for every placed widget of this kind. */
    suspend fun reloadAll(context: Context) {
        GlanceAppWidgetManager(context).getGlanceIds(javaClass).forEach { reload(context, it) }
    }
}
