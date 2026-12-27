package com.aijec.izmirtransit.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** One line on the widget, ready to draw: names and times are final text. */
data class LineRow(
    val lineCode: String,
    /** "Esbaş yönü". */
    val towards: String,
    /** Every stop of this direction, in travel order. */
    val stops: List<String>,
    /** The chosen stop, or null. */
    val target: Int?,
    val state: State,
) {
    sealed interface State {
        /** A bus after stop [last]; [times] are the clock times at each stop after it. */
        data class Bus(val last: Int, val passed: String, val times: List<String>, val targetMinutes: Int?) : State {
            fun timeAt(stop: Int): String = times.getOrNull(stop - last - 1).orEmpty()
        }

        /** [title] ("No bus right now"), and the next trip's clock time with what it is. */
        data class Message(val title: String, val time: String?, val timeLabel: String?) : State
    }
}

/** Small text that says how fresh the widget is. */
data class WidgetStatus(val text: String, val live: Boolean)

/**
 * Draws the line widget: one line as a close-up (plus a stop list when tall), several lines as
 * a row each. It is one picture because launchers can't lay out a bus between two stops, and
 * so that it looks the same on every phone.
 *
 * Measurements are in units of the design (372 wide), scaled to the widget's real size.
 */
class LineWidgetRenderer(private val typeface: Typeface) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val texts = HashMap<Int, TextPaint>()

    fun render(
        widthDp: Float,
        heightDp: Float,
        density: Float,
        cornerDp: Float,
        rows: List<LineRow>,
        palette: WidgetPalette,
        status: WidgetStatus,
        labels: Labels,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap((widthDp * density).toInt().coerceAtLeast(1), (heightDp * density).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val panel = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        val shape = Path().apply { addRoundRect(panel, cornerDp * density, cornerDp * density, Path.Direction.CW) }
        canvas.clipPath(shape)
        canvas.drawPath(shape, fill.color(palette.panel))
        val single = rows.singleOrNull()
        when {
            rows.isEmpty() -> canvas.scaled(density) {
                text(it, labels.empty, widthDp / 2, heightDp / 2, 15f, 600, palette.secondary, Paint.Align.CENTER, max = widthDp - 36f)
                refreshIcon(it, widthDp - 26f, 25f, palette)
            }
            single != null && heightDp / (widthDp / DESIGN_WIDTH).coerceIn(0.75f, 1.15f) >= TALL_FROM && single.state is LineRow.State.Bus -> {
                val scale = (widthDp / DESIGN_WIDTH).coerceIn(0.75f, 1.15f)
                canvas.scaled(scale * density) { tall(it, widthDp / scale, heightDp / scale, single, single.state, palette, status, labels) }
            }
            single != null -> {
                val slim = heightDp < SLIM_BELOW
                val scale = min(heightDp / (if (slim) 118f else 228f), widthDp / 330f).coerceIn(0.6f, 1.3f)
                canvas.scaled(scale * density) { closeUp(it, widthDp / scale, heightDp / scale, slim, single, palette, status, labels) }
            }
            else -> {
                val scale = min(heightDp / (32f + 98f * rows.size), widthDp / 330f).coerceIn(0.55f, 1.25f)
                canvas.scaled(scale * density) { several(it, widthDp / scale, heightDp / scale, rows, palette, status) }
            }
        }
        return bitmap
    }

    /** Words the drawing itself needs, already translated. */
    data class Labels(
        /** "2 stops" for a number of stops. */
        val stopsAway: (Int) -> String,
        /** "2 min", or "Now" for zero. */
        val minutes: (Int) -> String,
        /** "5 more stops" for the ones skipped in the list. */
        val skipped: (Int) -> String,
        /** Shown while there is nothing to draw yet. */
        val empty: String,
    )

    // ---- one line ----

    private fun closeUp(c: Canvas, w: Float, h: Float, slim: Boolean, row: LineRow, p: WidgetPalette, status: WidgetStatus, labels: Labels) {
        val state = row.state
        if (!slim) header(c, w, row, p, status) else refreshIcon(c, w - 24f, 22f, p)
        if (state is LineRow.State.Message) {
            message(c, w, if (slim) 0f else 36f, h, row.lineCode, state, p)
            return
        }
        state as LineRow.State.Bus
        val strip = if (slim) 0f else 52f
        // Extra height goes evenly above and below the picture.
        val top = if (slim) (h - 118f) / 2 else 44f + ((h - strip - 44f) - 124f) / 2
        val next = state.last + 1
        val half = w / 2 - 26f
        val right = if (slim) w - 44f else w - 18f
        text(c, "~${state.passed}", 18f, top + 21f, 30f, 800, p.text, max = half)
        text(c, "~${state.timeAt(next)}", right, top + 21f, 30f, 800, p.accent, Paint.Align.RIGHT, max = half)
        text(c, row.stops[state.last], 18f, top + 48f, 14f, 500, p.secondary, max = half)
        text(c, row.stops[next], w - 18f, top + 48f, 14f, 500, p.secondary, Paint.Align.RIGHT, max = half)
        val y = top + 94f
        val bus = w / 2
        // Nothing before the first stop or after the last one.
        c.drawRect(if (state.last == 0) 42f else 0f, y - 3f, bus, y + 3f, fill.color(p.past))
        c.drawRect(bus, y - 3f, if (next == row.stops.lastIndex) w - 42f else w, y + 3f, fill.color(p.accent))
        stopLast(c, 42f, y, 12f, p)
        if (row.target == next) stopMine(c, w - 42f, y, 13f, p) else stopAhead(c, w - 42f, y, 12f, 5f, p)
        bus(c, bus, y - 30f, 92f, row.lineCode, p)
        if (!slim) strip(c, w, h, row, state, p, labels)
    }

    /** The bottom band: the chosen stop, or without one the end of the line. */
    private fun strip(c: Canvas, w: Float, h: Float, row: LineRow, state: LineRow.State.Bus, p: WidgetPalette, labels: Labels) {
        val target = row.target
        c.drawRect(0f, h - 52f, w, h, fill.color(p.soft))
        val y = h - 26f
        val value = if (target != null) labels.minutes(state.targetMinutes ?: 0) else "~${state.timeAt(row.stops.lastIndex)}"
        val valueWidth = text(c, value, w - 18f, y, 20f, 800, if (target != null) p.text else p.onSoft, Paint.Align.RIGHT)
        var end = w - 18f - valueWidth - 10f
        if (target != null) end -= text(c, labels.stopsAway(target - state.last), end, y, 14f, 600, p.onSoft, Paint.Align.RIGHT) + 12f
        text(c, row.stops[target ?: row.stops.lastIndex], 18f, y, 14f, 600, p.onSoft, max = end - 18f)
    }

    private fun tall(c: Canvas, w: Float, h: Float, row: LineRow, state: LineRow.State.Bus, p: WidgetPalette, status: WidgetStatus, labels: Labels) {
        header(c, w, row, p, status)
        val x = 124f
        val names = 150f
        val next = state.last + 1
        val target = row.target
        // The rows below the next stop. A chosen stop further on is kept in view at the bottom.
        val space = ((h - LIST_TOP) / LIST_ROW).toInt()
        val after = (next + 1..row.stops.lastIndex).toList()
        val shown: List<Int?> = when {
            target == null || target <= next + space || space < 3 -> after.take(space)
            else -> after.take(space - 2) + listOf(null, target)
        }
        val endsHere = shown.size < space || shown.lastOrNull() == row.stops.lastIndex
        if (target == next) c.drawRect(0f, 160f, w, 206f, fill.color(p.soft))
        shown.forEachIndexed { i, stop -> if (stop != null && stop == target) c.drawRect(0f, LIST_TOP + i * LIST_ROW, w, LIST_TOP + (i + 1) * LIST_ROW, fill.color(p.soft)) }
        c.drawRect(x - 3f, if (state.last == 0) 72f else 58f, x + 3f, 130f, fill.color(p.past))
        val lineEnd = if (endsHere) (if (shown.isEmpty()) 183f else LIST_TOP + (shown.size - 0.5f) * LIST_ROW) else h
        c.drawRect(x - 3f, 130f, x + 3f, lineEnd, fill.color(p.accent))

        text(c, "~${state.passed}", 102f, 72f, 26f, 800, p.text, Paint.Align.RIGHT, max = 98f)
        stopLast(c, x, 72f, 12f, p)
        text(c, row.stops[state.last], names, 72f, 20f, 700, p.text, max = w - names - 18f)
        text(c, "~${state.timeAt(next)}", 102f, 183f, 26f, 800, p.accent, Paint.Align.RIGHT, max = 98f)
        if (target == next) stopMine(c, x, 183f, 13f, p) else stopAhead(c, x, 183f, 12f, 5f, p)
        val nextRight = if (target == next) text(c, labels.minutes(state.targetMinutes ?: 0), w - 18f, 183f, 18f, 800, p.text, Paint.Align.RIGHT) + 12f else 0f
        text(c, row.stops[next], names, 183f, 20f, 700, p.text, max = w - names - 18f - nextRight)
        bus(c, x, 99f, 92f, row.lineCode, p)

        shown.forEachIndexed { i, stop ->
            val y = LIST_TOP + (i + 0.5f) * LIST_ROW
            if (stop == null) {
                // The skipped stops: a gap in the line with how many there are.
                val before = shown.take(i).filterNotNull().lastOrNull() ?: next
                c.drawRect(x - 4f, y - 13f, x + 4f, y + 13f, fill.color(p.panelSolid))
                for (dot in -1..1) c.drawCircle(x, y + dot * 8f, 2.4f, fill.color(p.accent))
                text(c, labels.skipped((target ?: 0) - before - 1), names, y, 14f, 500, p.secondary, max = w - names - 18f)
                return@forEachIndexed
            }
            val mine = stop == target
            text(c, "~${state.timeAt(stop)}", 102f, y, 16f, 700, p.accent, Paint.Align.RIGHT)
            if (mine) stopMine(c, x, y, 11f, p) else stopAhead(c, x, y, 8f, 4f, p)
            val right = if (mine) text(c, labels.minutes(state.targetMinutes ?: 0), w - 18f, y, 16f, 800, p.text, Paint.Align.RIGHT) + 10f else 0f
            text(c, row.stops[stop], names, y, 16f, if (mine) 700 else 500, p.text, max = w - names - 18f - right)
        }
    }

    private fun header(c: Canvas, w: Float, row: LineRow, p: WidgetPalette, status: WidgetStatus) {
        val statusWidth = measure(status.text, 14f, 500) + if (status.live) 14f else 0f
        val used = text(c, row.towards, 18f, 25f, 14f, 600, p.text, max = w - 18f - 48f - 8f - statusWidth)
        status(c, 18f + used + 8f, 25f, 14f, p, status)
        refreshIcon(c, w - 26f, 25f, p)
    }

    /** No bus to draw: say so, with the next trip's time where the bus would be. */
    private fun message(c: Canvas, w: Float, top: Float, h: Float, line: String, state: LineRow.State.Message, p: WidgetPalette) {
        val middle = top + (h - top) / 2
        if (state.time == null) {
            bus(c, w / 2, middle - 38f, 70f, line, p, parked = true)
            text(c, state.title, w / 2, middle + 24f, 16f, 600, p.text, Paint.Align.CENTER, max = w - 36f)
            return
        }
        bus(c, 58f, middle - 20f, 80f, line, p, parked = true)
        val x = 116f
        text(c, state.title, x, middle - 32f, 14f, 600, p.secondary, max = w - x - 40f)
        text(c, state.time, x, middle, 34f, 800, p.text, max = w - x - 18f)
        text(c, state.timeLabel.orEmpty(), x, middle + 30f, 14f, 500, p.secondary, max = w - x - 18f)
    }

    // ---- several lines ----

    private fun several(c: Canvas, w: Float, h: Float, rows: List<LineRow>, p: WidgetPalette, status: WidgetStatus) {
        val top = 10f
        val height = (h - top - 22f) / rows.size
        rows.forEachIndexed { i, row ->
            c.save()
            c.translate(16f, top + i * height + (height - 92f) / 2)
            // The first row leaves room for the refresh button.
            lineRow(c, w - 32f, if (i == 0) w - 32f - 30f else w - 32f, row, p)
            c.restore()
        }
        refreshIcon(c, w - 26f, 24f, p)
        status(c, 18f, h - 17f, 11f, p, status)
    }

    private fun lineRow(c: Canvas, w: Float, labelEnd: Float, row: LineRow, p: WidgetPalette) {
        val y = 62f
        val state = row.state
        if (state is LineRow.State.Message) {
            c.drawRect(0f, y - 2f, w, y + 2f, fill.color(p.past))
            bus(c, 34f, y - 17f, 56f, row.lineCode, p, parked = true)
            text(c, state.title, 74f, 14f, 13f, 600, p.text, max = labelEnd - 74f)
            text(c, listOfNotNull(state.timeLabel, state.time).joinToString("  "), 74f, 34f, 13f, 500, p.secondary, max = labelEnd - 74f)
            return
        }
        state as LineRow.State.Bus
        val count = min(WINDOW, row.stops.size)
        val first = (state.last - 3).coerceIn(0, row.stops.size - count)
        val at = state.last - first
        // The gap with the bus in it is wide; the other stops share what is left.
        val step = if (count > 2) min(42f, (w - 12f - BUS_GAP) / (count - 2)) else 0f
        val gap = w - 12f - step * (count - 2)
        val xs = List(count) { i -> 6f + i * step + if (i > at) gap - step else 0f }
        val busX = (xs[at] + xs[at + 1]) / 2
        c.drawRect(if (first == 0) xs.first() else 0f, y - 2f, busX, y + 2f, fill.color(p.past))
        c.drawRect(busX, y - 2f, if (first + count == row.stops.size) xs.last() else w, y + 2f, fill.color(p.accent))
        for (i in xs.indices) when {
            i < at -> c.drawCircle(xs[i], y, 6f, fill.color(p.past))
            i == at -> stopLast(c, xs[i], y, 11f, p)
            first + i == row.target -> stopMine(c, xs[i], y, 9f, p)
            i == at + 1 -> stopAhead(c, xs[i], y, 8f, 3f, p)
            else -> stopAhead(c, xs[i], y, 6f, 3f, p)
        }
        // Two labels of up to 100, kept apart and inside the widget.
        val nextLabel = xs[at + 1].coerceIn(150f, (labelEnd - 44f).coerceAtLeast(150f))
        val lastLabel = xs[at].coerceIn(44f, nextLabel - 100f)
        val width = min(100f, nextLabel - lastLabel) - 6f
        text(c, "~${state.passed}", lastLabel, 10f, 17f, 700, p.text, Paint.Align.CENTER)
        text(c, "~${state.timeAt(state.last + 1)}", nextLabel, 10f, 17f, 700, p.accent, Paint.Align.CENTER)
        text(c, row.stops[state.last], lastLabel, 28f, 12f, 500, p.secondary, Paint.Align.CENTER, max = width)
        text(c, row.stops[state.last + 1], nextLabel, 28f, 12f, 500, p.secondary, Paint.Align.CENTER, max = width)
        bus(c, busX, y - 17f, 56f, row.lineCode, p)
    }

    // ---- pieces ----

    private fun bus(c: Canvas, x: Float, top: Float, width: Float, line: String, p: WidgetPalette, parked: Boolean = false) {
        val k = width / 92f
        val height = 44f * k
        val rim = if (parked) p.secondary else p.busRim
        val body = Path().apply {
            addRoundRect(
                RectF(x - width / 2, top, x + width / 2, top + height),
                floatArrayOf(10f * k, 10f * k, 14f * k, 14f * k, 6f * k, 6f * k, 6f * k, 6f * k),
                Path.Direction.CW,
            )
        }
        c.drawPath(body, fill.color(rim))
        val inner = 3f * k
        val inside = Path().apply {
            addRoundRect(
                RectF(x - width / 2 + inner, top + inner, x + width / 2 - inner, top + height - inner),
                floatArrayOf(7f * k, 7f * k, 11f * k, 11f * k, 3f * k, 3f * k, 3f * k, 3f * k),
                Path.Direction.CW,
            )
        }
        c.drawPath(inside, fill.color(if (parked) p.panelSolid else p.bus))
        for (offset in listOf(-23.5f, 24.5f)) {
            c.drawCircle(x + offset * k, top + 43.5f * k, 8.5f * k, fill.color(rim))
            c.drawCircle(x + offset * k, top + 43.5f * k, 4.6f * k, fill.color(p.wheel))
        }
        text(c, line, x, top + height * 0.47f, if (line.length > 3) 20f * k else 25f * k, 800, if (parked) p.secondary else p.busText, Paint.Align.CENTER, max = width - 12f * k)
    }

    private fun stopLast(c: Canvas, x: Float, y: Float, r: Float, p: WidgetPalette) = c.drawCircle(x, y, r, fill.color(p.text))

    private fun stopAhead(c: Canvas, x: Float, y: Float, r: Float, ring: Float, p: WidgetPalette) {
        c.drawCircle(x, y, r, fill.color(p.accent))
        c.drawCircle(x, y, r - ring, fill.color(p.panelSolid))
    }

    /** The chosen stop: filled, where the others are hollow. On a light widget hollow is white, so there it gets a dot. */
    private fun stopMine(c: Canvas, x: Float, y: Float, r: Float, p: WidgetPalette) {
        val light = ColorUtils.calculateLuminance(p.panelSolid) > 0.5
        c.drawCircle(x, y, r, fill.color(p.accent))
        c.drawCircle(x, y, r * if (light) 0.72f else 0.58f, fill.color(0xFFFFFFFF.toInt()))
        if (light) c.drawCircle(x, y, r * 0.48f, fill.color(p.accent))
    }

    private fun status(c: Canvas, x: Float, y: Float, size: Float, p: WidgetPalette, status: WidgetStatus) {
        var start = x
        if (status.live) {
            c.drawCircle(x + 4f, y, size * 0.29f, fill.color(p.live))
            start += 14f
        }
        text(c, status.text, start, y, size, 500, p.secondary)
    }

    private fun refreshIcon(c: Canvas, x: Float, y: Float, p: WidgetPalette) {
        stroke.color = p.accent
        stroke.strokeWidth = 2f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        c.drawArc(RectF(x - 6.5f, y - 6.5f, x + 6.5f, y + 6.5f), -20f, -290f, false, stroke)
        c.drawPath(Path().apply { moveTo(x + 7f, y - 7.5f); lineTo(x + 7f, y - 2.4f); lineTo(x + 1.9f, y - 2.4f) }, stroke)
    }

    /** Draws one line of text centred on [y], shortened to [max]; returns its width. */
    private fun text(c: Canvas, value: String, x: Float, y: Float, size: Float, weight: Int, color: Int, align: Paint.Align = Paint.Align.LEFT, max: Float = Float.MAX_VALUE): Float {
        if (value.isEmpty() || max <= 0f) return 0f
        val paint = paint(size, weight)
        paint.color = color
        val shown = if (max == Float.MAX_VALUE || paint.measureText(value) <= max) value else TextUtils.ellipsize(value, paint, max, TextUtils.TruncateAt.END).toString()
        paint.textAlign = align
        c.drawText(shown, x, y + size * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT
        return paint.measureText(shown)
    }

    private fun measure(value: String, size: Float, weight: Int) = paint(size, weight).measureText(value)

    private fun paint(size: Float, weight: Int): TextPaint = texts.getOrPut(weight) {
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).also {
            it.typeface = typeface
            it.fontVariationSettings = "'wght' $weight"
            it.fontFeatureSettings = "tnum"
        }
    }.also { it.textSize = size }

    private fun Paint.color(argb: Int): Paint = apply { color = argb }

    private inline fun Canvas.scaled(scale: Float, draw: (Canvas) -> Unit) {
        save()
        scale(scale, scale)
        draw(this)
        restore()
    }

    private companion object {
        const val DESIGN_WIDTH = 372f

        /** Design units of height from which one line gets its stop list. */
        const val TALL_FROM = 300f

        /** Below this many dp there is room for the picture only. */
        const val SLIM_BELOW = 146f
        const val LIST_TOP = 208f
        const val LIST_ROW = 46f

        /** Stops drawn in a row, and the space the bus takes between two of them. */
        const val WINDOW = 8
        const val BUS_GAP = 106f
    }
}
