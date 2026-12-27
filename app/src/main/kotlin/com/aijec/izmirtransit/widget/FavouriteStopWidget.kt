package com.aijec.izmirtransit.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aijec.izmirtransit.MainActivity
import com.aijec.izmirtransit.R
import com.aijec.izmirtransit.core.data.live.FetchResult
import com.aijec.izmirtransit.core.data.repository.FavouritesRepository
import com.aijec.izmirtransit.core.data.repository.LiveBusRepository
import com.aijec.izmirtransit.core.data.repository.StopRepository
import com.aijec.izmirtransit.core.data.repository.TimetableRepository
import com.aijec.izmirtransit.core.model.ApproachingBus
import com.aijec.izmirtransit.core.model.ScheduledDeparture
import com.aijec.izmirtransit.core.model.Stop
import com.aijec.izmirtransit.core.model.isBusCode
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Home-screen widget: a stop chosen per widget ([WidgetConfigActivity]; the first favourite
 * by default) with its next three arrivals, or a station or pier with its next three
 * departures as clock times. Widgets can't poll every 15 s like the app, so it refreshes
 * every 15 minutes (the Android minimum) and whenever the refresh button is tapped; the
 * "updated" time says how fresh it is.
 */
class FavouriteStopWidget : GlanceAppWidget() {
    /** Holds [REFRESHED], so an update reaches a widget Glance still keeps awake from the last one. */
    override val stateDefinition = PreferencesGlanceStateDefinition

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun favourites(): FavouritesRepository
        fun stops(): StopRepository
        fun live(): LiveBusRepository
        fun clock(): Clock
    }

    internal sealed interface Content {
        data object NoFavourite : Content
        data class Arrivals(val stop: Stop, val buses: List<ApproachingBus>?, val updatedAt: String) : Content
        data class Board(val stop: Stop, val departures: List<ScheduledDeparture>, val updatedAt: String) : Content
    }

    /** What to draw, and the theme's colours for a light and a dark phone. */
    private class Loaded(val content: Content, val look: Look)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val first = load(context, id)
        provideContent {
            // Glance runs this function once and then only recomposes for up to a minute, so
            // later updates load again when the stamp changes.
            val stamp = currentState(REFRESHED) ?: 0L
            val shown = remember { stamp }
            val loaded by produceState(first, stamp) { if (stamp != shown) value = load(context, id) }
            Widget(context, loaded.content, loaded.look)
        }
    }

    private suspend fun load(context: Context, id: GlanceId): Loaded {
        val deps = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrNull()
        val favourites = deps.favourites().favourites.first().stopCodes
        val stopCode = appWidgetId?.let { WidgetStops.get(context, it) } ?: favourites.firstOrNull()
        val stop = stopCode?.let { deps.stops().stop(it) }
        val now = TimetableRepository.localNow(deps.clock())
        val time = now.format(DateTimeFormatter.ofPattern("HH:mm"))
        val content = when {
            stop == null -> Content.NoFavourite
            isBusCode(stop.code) -> Content.Arrivals(stop, (deps.live().stopArrivalsOnce(stop.code) as? FetchResult.Success)?.value, time)
            else -> {
                // Clock times, not countdowns, so they stay right between refreshes.
                val moment = TimetableRepository.serviceMoment(now)
                Content.Board(stop, deps.stops().scheduledDepartures(stop.code, moment.serviceDay, moment.minutesAfterMidnight, BOARD_ROWS), time)
            }
        }
        val theme = appWidgetId?.let { WidgetThemes.get(context, it) } ?: WidgetTheme()
        return Loaded(content, Look(theme.palette(context, phoneIsDark = false), theme.palette(context, phoneIsDark = true)))
    }

    /** A theme's colours as Glance wants them: one for day, one for night. */
    internal class Look(day: WidgetPalette, night: WidgetPalette) {
        val panel = provider(day.panel, night.panel)
        val text = provider(day.text, night.text)
        val secondary = provider(day.secondary, night.secondary)
        val accent = provider(day.accent, night.accent)
        val soft = provider(day.soft, night.soft)
        val onSoft = provider(day.onSoft, night.onSoft)

        private fun provider(day: Int, night: Int) = ColorProvider(day = Color(day), night = Color(night))
    }

    @androidx.compose.runtime.Composable
    internal fun Widget(context: Context, content: Content, look: Look) {
        val openApp = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        when (content) {
            is Content.Arrivals -> openApp.putExtra(MainActivity.EXTRA_OPEN_STOP, content.stop.code)
            is Content.Board -> openApp.putExtra(MainActivity.EXTRA_OPEN_STOP, content.stop.code)
            Content.NoFavourite -> Unit
        }
        Column(
            GlanceModifier
                .fillMaxSize()
                .cornerRadius(22.dp)
                .background(look.panel)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clickable(actionStartActivity(openApp)),
        ) {
            when (content) {
                Content.NoFavourite -> {
                    Text(context.getString(R.string.widget_title), style = TextStyle(color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                    Spacer(GlanceModifier.height(6.dp))
                    Text(context.getString(R.string.widget_no_favourite), style = TextStyle(color = look.secondary, fontSize = 13.sp))
                }
                is Content.Board -> {
                    Header(context, content.stop.name, look)
                    Spacer(GlanceModifier.height(6.dp))
                    if (content.departures.isEmpty()) {
                        Text(context.getString(R.string.widget_no_departures), style = TextStyle(color = look.secondary, fontSize = 13.sp))
                    } else {
                        content.departures.forEach { departure -> DepartureRow(departure, look) }
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Text(context.getString(R.string.widget_updated, content.updatedAt), style = TextStyle(color = look.secondary, fontSize = 11.sp))
                }
                is Content.Arrivals -> {
                    Header(context, content.stop.name, look)
                    Spacer(GlanceModifier.height(6.dp))
                    val buses = content.buses
                    when {
                        buses == null -> Text(context.getString(R.string.widget_unavailable), style = TextStyle(color = look.secondary, fontSize = 13.sp))
                        buses.isEmpty() -> Text(context.getString(R.string.widget_none), style = TextStyle(color = look.secondary, fontSize = 13.sp))
                        else -> buses.take(3).forEach { bus -> ArrivalRow(context, bus, look) }
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Text(context.getString(R.string.widget_updated, content.updatedAt), style = TextStyle(color = look.secondary, fontSize = 11.sp))
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Header(context: Context, name: String, look: Look) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                maxLines = 1,
                style = TextStyle(color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.defaultWeight(),
            )
            Image(
                ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = context.getString(R.string.widget_refresh),
                colorFilter = ColorFilter.tint(look.accent),
                modifier = GlanceModifier.size(28.dp).padding(4.dp).clickable(actionRunCallback<RefreshAction>()),
            )
        }
    }

    @androidx.compose.runtime.Composable
    private fun DepartureRow(departure: ScheduledDeparture, look: Look) {
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.cornerRadius(10.dp).background(look.soft).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(departure.line.displayCode, style = TextStyle(color = look.onSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium))
            }
            Spacer(GlanceModifier.width(8.dp))
            Text(departure.headsign, maxLines = 1, style = TextStyle(color = look.secondary, fontSize = 12.sp), modifier = GlanceModifier.defaultWeight())
            Text(
                TimetableRepository.formatClock(departure.minutesAfterMidnight),
                style = TextStyle(color = look.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            )
        }
    }

    @androidx.compose.runtime.Composable
    private fun ArrivalRow(context: Context, bus: ApproachingBus, look: Look) {
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.cornerRadius(10.dp).background(look.soft).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(bus.lineCode, style = TextStyle(color = look.onSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium))
            }
            Spacer(GlanceModifier.width(8.dp))
            Text(
                context.resources.getQuantityString(R.plurals.widget_stops, bus.stopsRemaining, bus.stopsRemaining),
                style = TextStyle(color = look.secondary, fontSize = 12.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            Text(
                if (bus.eta.minutes <= 0) context.getString(R.string.widget_now) else context.getString(R.string.widget_minutes, bus.eta.minutes),
                style = TextStyle(color = look.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            )
        }
    }

    companion object {
        private const val BOARD_ROWS = 3
        private val REFRESHED = longPreferencesKey("refreshed")

        /** Loads and redraws one placed widget. */
        suspend fun refresh(context: Context, id: GlanceId) {
            updateAppWidgetState(context, id) { it[REFRESHED] = System.currentTimeMillis() }
            FavouriteStopWidget().update(context, id)
        }

        suspend fun refreshAll(context: Context) =
            GlanceAppWidgetManager(context).getGlanceIds(FavouriteStopWidget::class.java).forEach { refresh(context, it) }
    }
}

/** The refresh button on the widget. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        FavouriteStopWidget.refresh(context, glanceId)
    }
}

class FavouriteStopWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FavouriteStopWidget()

    /** First widget placed: start the periodic refresh. */
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedule(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach {
            WidgetStops.set(context, it, null)
            WidgetThemes.remove(context, it)
        }
    }

    /** Last widget removed: stop it, so the app does no background work for nothing. */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefreshWorker.cancelIfUnused(context)
    }
}

/** Refreshes widgets every 15 minutes while at least one is on the home screen. */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        FavouriteStopWidget.refreshAll(applicationContext)
        // While a tap keeps the line widgets live they are being refreshed anyway.
        if (!LineWidgetWorker.isLive) LineWidgets.refresh(applicationContext, live = false)
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "widget-refresh"

        /** Once the last widget of either kind is gone, so the app does no background work for nothing. */
        fun cancelIfUnused(context: Context) {
            val stopWidgets = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FavouriteStopWidgetReceiver::class.java))
            if (stopWidgets.isEmpty() && LineWidgets.ids(context).isEmpty()) WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
