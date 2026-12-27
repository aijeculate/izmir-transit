package com.aijec.izmirtransit.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.res.ResourcesCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.aijec.izmirtransit.MainActivity
import com.aijec.izmirtransit.R
import com.aijec.izmirtransit.core.data.live.FetchResult
import com.aijec.izmirtransit.core.data.live.LineProgressTracker
import com.aijec.izmirtransit.core.data.live.LineStops
import com.aijec.izmirtransit.core.data.repository.LineRepository
import com.aijec.izmirtransit.core.data.repository.LiveBusRepository
import com.aijec.izmirtransit.core.data.repository.TimetableRepository
import com.aijec.izmirtransit.core.model.Direction
import com.aijec.izmirtransit.core.model.Line
import com.aijec.izmirtransit.core.model.LineRoute
import com.aijec.izmirtransit.core.model.LiveBus
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.sqrt
import com.aijec.izmirtransit.core.ui.R as UiR

/** One line on a line widget: which way, and optionally the stop the user gets on at. */
data class LineChoice(val lineCode: String, val direction: Direction, val stopCode: String? = null)

/** The lines each placed line widget shows, by app-widget id. */
object LineChoices {
    /** More rows than this are too small to read. */
    const val MAX_LINES = 3

    private fun prefs(context: Context) = context.getSharedPreferences("line_widgets", Context.MODE_PRIVATE)

    fun get(context: Context, appWidgetId: Int): List<LineChoice> = decode(prefs(context).getString("$appWidgetId", null))

    fun set(context: Context, appWidgetId: Int, choices: List<LineChoice>) = prefs(context).edit().putString("$appWidgetId", encode(choices)).apply()

    fun remove(context: Context, appWidgetId: Int) = prefs(context).edit().remove("$appWidgetId").apply()

    fun encode(choices: List<LineChoice>): String = choices.joinToString(",") { "${it.lineCode}:${it.direction.datasetCode}:${it.stopCode.orEmpty()}" }

    fun decode(text: String?): List<LineChoice> = text.orEmpty().split(',').mapNotNull { token ->
        val parts = token.split(':')
        val direction = parts.getOrNull(1)?.toIntOrNull()?.let(Direction::fromDatasetCode) ?: return@mapNotNull null
        LineChoice(parts[0], direction, parts.getOrNull(2)?.takeIf { it.isNotEmpty() })
    }.take(MAX_LINES)
}

/**
 * Loads and draws the line widgets: where a bus is on its line, when it passed the last stop
 * and when it should be at the next. Widgets can't be live all the time, so they refresh every
 * 15 minutes with the other widget ([WidgetRefreshWorker]), and tapping refresh keeps them
 * live for some minutes ([LineWidgetWorker]).
 */
object LineWidgets {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun lines(): LineRepository
        fun live(): LiveBusRepository
        fun timetable(): TimetableRepository
        fun clock(): Clock
    }

    private class Loaded(val rows: List<LineRow>, val at: Instant)

    private val mutex = Mutex()
    private val pollers = HashMap<String, LiveBusRepository.LinePoller>()
    private val trackers = HashMap<Pair<String, Direction>, Tracker>()
    private val loaded = ConcurrentHashMap<Int, Loaded>()

    private class Tracker(val route: LineRoute, val progress: LineProgressTracker)

    fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, LineWidgetReceiver::class.java)) ?: IntArray(0)

    /** Forgets routes after the static data was replaced. */
    suspend fun clear() = mutex.withLock {
        pollers.clear()
        trackers.clear()
    }

    fun forget(appWidgetId: Int) {
        loaded.remove(appWidgetId)
    }

    /** Fetches every shown line once and redraws all line widgets. */
    suspend fun refresh(context: Context, live: Boolean) {
        val choices = ids(context).associateWith { LineChoices.get(context, it) }
        if (choices.isEmpty()) return
        val deps = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
        mutex.withLock {
            val fetched = choices.values.flatten().map { it.lineCode }.distinct().associateWith { code ->
                pollers.getOrPut(code) { deps.live().linePoller(code) }.fetch()
            }
            val now = deps.clock().instant()
            choices.forEach { (id, lines) ->
                val previous = loaded[id]
                // One failed fetch shouldn't wipe a picture that is still about right.
                val keep = previous != null && previous.rows.size == lines.size && Duration.between(previous.at, now) < KEEP_AFTER_FAILURE &&
                    lines.isNotEmpty() && lines.all { fetched[it.lineCode] is FetchResult.Failure }
                if (!keep) loaded[id] = Loaded(lines.mapNotNull { row(context, deps, it, fetched.getValue(it.lineCode), now) }, now)
            }
        }
        choices.keys.forEach { draw(context, it, live) }
    }

    /** Redraws from what is already loaded: a new size or theme, or a new freshness text. */
    fun redraw(context: Context, live: Boolean = false, refreshing: Boolean = false) = ids(context).forEach { draw(context, it, live, refreshing) }

    fun isLoaded(appWidgetId: Int) = loaded.containsKey(appWidgetId)

    private suspend fun row(context: Context, deps: Dependencies, choice: LineChoice, result: FetchResult<List<LiveBus>>, now: Instant): LineRow? {
        val line = deps.lines().line(choice.lineCode) ?: return null
        val tracker = trackers[choice.lineCode to choice.direction] ?: run {
            val route = deps.lines().routes(choice.lineCode).firstOrNull { it.direction == choice.direction && it.stops.size >= 2 } ?: return null
            Tracker(route, LineProgressTracker(LineStops(route))).also { trackers[choice.lineCode to choice.direction] = it }
        }
        val route = tracker.route
        val target = choice.stopCode?.let { code -> route.stops.indexOfFirst { it.code == code } }?.takeIf { it > 0 }
        val buses = (result as? FetchResult.Success)?.value?.filter { it.direction == choice.direction }
        val progress = buses?.let { tracker.progress.progress(it, target, now) }
        val state = if (progress != null) {
            LineRow.State.Bus(
                last = progress.lastStop,
                passed = clock(progress.passedAt),
                times = progress.arrivals.map(::clock),
                targetMinutes = target?.let { progress.arrivalAt(it) }?.let { minutesUntil(it, now) },
            )
        } else {
            val title = when {
                buses == null -> R.string.widget_unavailable
                buses.isNotEmpty() && target != null -> R.string.line_widget_none_to_stop
                else -> R.string.line_widget_none
            }
            val next = nextDeparture(deps, choice)
            LineRow.State.Message(
                title = context.getString(title),
                time = next?.let(TimetableRepository::formatClock),
                timeLabel = next?.let { context.getString(R.string.line_widget_next_trip) },
            )
        }
        return LineRow(line.displayCode, towards(context, line, choice.direction), route.stops.map { it.name }, target, state)
    }

    private suspend fun nextDeparture(deps: Dependencies, choice: LineChoice): Int? {
        val moment = TimetableRepository.serviceMoment(TimetableRepository.localNow(deps.clock()))
        val day = deps.timetable().departures(choice.lineCode, moment.serviceDay, choice.direction)
        return day.getOrNull(TimetableRepository.nextDepartureIndex(day, moment.minutesAfterMidnight))?.minutesAfterMidnight
    }

    fun towards(context: Context, line: Line, direction: Direction): String =
        context.getString(R.string.line_widget_towards, titleCase(if (direction == Direction.OUTBOUND) line.destination else line.origin))

    /** "ESBAŞ AKTARMA MERKEZİ" → "Esbaş Aktarma Merkezi", with Turkish letters. */
    internal fun titleCase(name: String): String = name.trim().split(Regex("\\s+")).joinToString(" ") { word ->
        val lower = word.lowercase(TURKISH)
        val first = lower.indexOfFirst { it.isLetter() }
        if (first < 0) lower else lower.substring(0, first) + lower.substring(first, first + 1).uppercase(TURKISH) + lower.substring(first + 1)
    }

    internal fun clock(at: Instant): String = CLOCK.format(at.atZone(TimetableRepository.IZMIR_ZONE))

    internal fun minutesUntil(at: Instant, now: Instant): Int = ceil(Duration.between(now, at).toMillis().coerceAtLeast(0) / 60_000.0).toInt()

    // ---- drawing ----

    private fun draw(context: Context, id: Int, live: Boolean, refreshing: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context)
        val data = loaded[id]
        val theme = WidgetThemes.get(context, id)
        val (width, height) = size(context, manager.getAppWidgetOptions(id))
        val status = when {
            refreshing -> WidgetStatus(context.getString(R.string.line_widget_refreshing), live = false)
            data == null -> WidgetStatus("", live = false)
            live -> WidgetStatus(context.getString(R.string.line_widget_live, clock(data.at)), live = true)
            else -> WidgetStatus(context.getString(R.string.widget_updated, clock(data.at)), live = false)
        }
        val rows = data?.rows.orEmpty()
        val choices = LineChoices.get(context, id)
        // Two pictures when the theme follows the phone; its night resources pick the right one.
        val phone = theme.mode == WidgetMode.PHONE
        val views = RemoteViews(context.packageName, if (phone) R.layout.line_widget_phone else R.layout.line_widget)
        fun picture(dark: Boolean) = LineWidgetPictures.render(context, width, height, rows, theme.palette(context, dark), status, copies = if (phone) 2 else 1)
        if (phone) {
            views.setImageViewBitmap(R.id.line_widget_day, picture(dark = false))
            views.setImageViewBitmap(R.id.line_widget_night, picture(dark = true))
        } else {
            views.setImageViewBitmap(R.id.line_widget_picture, picture(dark = true))
        }
        views.setContentDescription(R.id.line_widget_root, describe(context, rows, status))
        views.setOnClickPendingIntent(R.id.line_widget_refresh, refreshIntent(context))
        ROW_IDS.forEachIndexed { i, view ->
            // Before the first load the whole widget opens the app.
            val shown = i < rows.size.coerceAtLeast(1)
            views.setViewVisibility(view, if (shown) View.VISIBLE else View.GONE)
            if (shown) views.setOnClickPendingIntent(view, openIntent(context, id, i, choices.getOrNull(i)))
        }
        manager.updateAppWidget(id, views)
    }

    /** What TalkBack reads instead of the picture. */
    private fun describe(context: Context, rows: List<LineRow>, status: WidgetStatus): String = rows.joinToString(". ", postfix = ". ${status.text}") { row ->
        when (val state = row.state) {
            is LineRow.State.Message -> listOfNotNull(row.lineCode, row.towards, state.title, state.timeLabel, state.time).joinToString(", ")
            is LineRow.State.Bus -> context.getString(
                R.string.line_widget_description_row,
                row.lineCode, row.towards, row.stops[state.last], state.passed, row.stops[state.last + 1], state.timeAt(state.last + 1),
            )
        }
    }

    private fun size(context: Context, options: Bundle): Pair<Float, Float> {
        val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val width = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val height = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        return (if (width > 0) width else 340).toFloat() to (if (height > 0) height else 190).toFloat()
    }

    private fun refreshIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, LineWidgetReceiver::class.java).setAction(LineWidgetReceiver.ACTION_REFRESH),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openIntent(context: Context, id: Int, row: Int, choice: LineChoice?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (choice != null) {
            // A stop of the shown direction, so the line opens facing the same way.
            val from = choice.stopCode ?: trackers[choice.lineCode to choice.direction]?.route?.stops?.firstOrNull()?.code
            intent.putExtra(MainActivity.EXTRA_OPEN_LINE, choice.lineCode).putExtra(MainActivity.EXTRA_OPEN_LINE_STOP, from)
        }
        return PendingIntent.getActivity(context, id * 10 + row, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private val ROW_IDS = listOf(R.id.line_widget_row1, R.id.line_widget_row2, R.id.line_widget_row3)
    private val TURKISH: Locale = Locale.forLanguageTag("tr")
    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val KEEP_AFTER_FAILURE: Duration = Duration.ofMinutes(3)
}

/** Renders the widget's picture, for the home screen and for the preview on the setup screen. */
object LineWidgetPictures {
    @Volatile private var renderer: LineWidgetRenderer? = null

    fun render(context: Context, widthDp: Float, heightDp: Float, rows: List<LineRow>, palette: WidgetPalette, status: WidgetStatus, copies: Int = 1) =
        synchronized(this) {
            val drawing = renderer ?: LineWidgetRenderer(requireNotNull(ResourcesCompat.getFont(context, UiR.font.inter_variable))).also { renderer = it }
            val metrics = context.resources.displayMetrics
            // Android refuses widgets whose pictures need more memory than 1.5 screens.
            val budget = 1.2 * metrics.widthPixels * metrics.heightPixels / copies
            val wanted = widthDp * heightDp * metrics.density * metrics.density
            val density = if (wanted > budget) metrics.density * sqrt(budget / wanted).toFloat() else metrics.density
            drawing.render(widthDp, heightDp, density, corner(context), rows, palette, status, labels(context))
        }

    private fun labels(context: Context) = LineWidgetRenderer.Labels(
        stopsAway = { context.resources.getQuantityString(R.plurals.widget_stops, it, it) },
        minutes = { if (it <= 0) context.getString(R.string.widget_now) else context.getString(R.string.widget_minutes, it) },
        skipped = { context.resources.getQuantityString(R.plurals.line_widget_skipped, it, it) },
        empty = context.getString(R.string.line_widget_loading),
    )

    /** The launcher's own widget corners where Android has them. */
    private fun corner(context: Context): Float =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / context.resources.displayMetrics.density
        } else {
            22f
        }
}

class LineWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetRefreshWorker.schedule(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Also after a restart or an app update, when nothing is loaded yet.
        WidgetRefreshWorker.schedule(context)
        LineWidgetWorker.once(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        // Resized: draw for the new size at once, from what is loaded.
        if (LineWidgets.isLoaded(id)) background { LineWidgets.redraw(context, live = LineWidgetWorker.isLive) } else LineWidgetWorker.once(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            background { LineWidgets.redraw(context, refreshing = true) }
            LineWidgetWorker.live(context)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach {
        LineChoices.remove(context, it)
        WidgetThemes.remove(context, it)
        LineWidgets.forget(it)
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(LineWidgetWorker.LIVE_NAME)
        WidgetRefreshWorker.cancelIfUnused(context)
    }

    /** Drawing takes some milliseconds, so it leaves the main thread; the system waits for it. */
    private fun background(work: () -> Unit) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                work()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.aijec.izmirtransit.widget.LINE_REFRESH"
    }
}

/**
 * Refreshes the line widgets: once, or every 20 s for about ten minutes after a tap on
 * refresh. Live updates stop as soon as the screen goes off. It is ordinary background work,
 * which Android allows ten minutes, so there is no notification.
 */
class LineWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!inputData.getBoolean(KEY_LIVE, false)) {
            LineWidgets.refresh(context, live = isLive)
            return Result.success()
        }
        liveRun = id
        val power = context.getSystemService(PowerManager::class.java)
        val end = SystemClock.elapsedRealtime() + LIVE_MILLIS
        try {
            while (SystemClock.elapsedRealtime() < end && power.isInteractive && LineWidgets.ids(context).isNotEmpty()) {
                LineWidgets.refresh(context, live = true)
                delay(POLL_MILLIS)
            }
        } finally {
            // A second tap replaces this run; then the new one owns the picture.
            if (liveRun == id) {
                liveRun = null
                withContext(NonCancellable + Dispatchers.Default) { LineWidgets.redraw(context, live = false) }
            }
        }
        return Result.success()
    }

    companion object {
        const val LIVE_NAME = "line-widget-live"
        private const val ONCE_NAME = "line-widget-once"
        private const val KEY_LIVE = "live"

        /** Android stops ordinary work after ten minutes; end just before, tidily. */
        private const val LIVE_MILLIS = 9 * 60_000L + 30_000L

        /** Positions change about every 30 s at the source. */
        private const val POLL_MILLIS = 20_000L

        @Volatile private var liveRun: UUID? = null
        val isLive: Boolean get() = liveRun != null

        fun live(context: Context) {
            val request = OneTimeWorkRequestBuilder<LineWidgetWorker>().setInputData(workDataOf(KEY_LIVE to true)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(LIVE_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        fun once(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE_NAME, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<LineWidgetWorker>().build())
        }
    }
}
