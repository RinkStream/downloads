package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rinkstream.pricehawk.core.History
import com.rinkstream.pricehawk.core.model.PricePoint
import com.rinkstream.pricehawk.core.model.TrackedItem

private enum class Range(val label: String, val days: Long?) {
    W("1W", 7), M("1M", 30), Q("3M", 90), Y("1Y", 365), ALL("All", null)
}

private data class Series(val name: String, val color: Color, val points: List<Pair<Long, Double>>)

/**
 * Price history: the best price you could buy at each check (step line, since a price holds
 * until it changes), optionally with each store's own line. Drag across it to read values.
 */
@Composable
fun PriceChart(item: TrackedItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var range by rememberSaveable { mutableStateOf(Range.ALL) }
    var byStore by rememberSaveable { mutableStateOf(false) }
    var scrubX by remember { mutableStateOf<Float?>(null) }
    var widthPx by remember { mutableStateOf(1f) }

    val now = System.currentTimeMillis()
    val since = range.days?.let { now - it * History.DAY }
    val all = item.history
    val inRange = all.filter { since == null || it.time >= since }
    // Carry the last price from before the range in, so the line starts at the left edge.
    val before = if (since != null) all.lastOrNull { it.time < since && it.bestCad != null } else null
    val pts: List<PricePoint> = (listOfNotNull(before?.copy(time = since!!)) + inRange)

    val best = Series("Best price", P.c.ink, pts.mapNotNull { p -> p.bestCad?.let { p.time to it } })
    val storeSeries = if (byStore) {
        History.stores(item).take(P.c.chart.size).mapIndexed { i, store ->
            Series(store, P.c.chart[i], pts.mapNotNull { p -> p.stores[store]?.let { p.time to it } })
        }.filter { it.points.isNotEmpty() }
    } else emptyList()
    val series = if (byStore) storeSeries + best else listOf(best)

    Column(modifier) {
        val values = series.flatMap { s -> s.points.map { it.second } }
        if (best.points.size < 2 && !byStore) {
            Text(
                "The chart fills in as PriceHawk checks prices. Each check adds a point.",
                style = MaterialTheme.typography.bodyMedium, color = P.c.muted,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else if (values.isNotEmpty()) {
            val lo = values.min()
            val hi = values.max()
            val pad = ((hi - lo) * 0.18).coerceAtLeast(hi * 0.01).coerceAtLeast(1.0)
            val yMin = lo - pad
            val yMax = hi + pad
            val tStart = series.flatMap { s -> s.points.map { it.first } }.min()
            val tEnd = maxOf(now, series.flatMap { s -> s.points.map { it.first } }.max())
            val span = (tEnd - tStart).coerceAtLeast(1)

            // Readout for the scrub position (or the latest value).
            val readTime = scrubX?.let { tStart + (it / widthPx * span).toLong() }
            Box {
                Column {
                    ScrubReadout(best, readTime, context)
                    Spacer(Modifier.height(10.dp))
                    val ink = P.c.ink
                    val grid = P.c.hairline
                    val muted = P.c.muted
                    val accentFill = P.c.accent
                    Canvas(
                        Modifier.fillMaxWidth().height(180.dp)
                            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                            .pointerInput(series) {
                                detectDragGestures(
                                    onDragStart = { scrubX = it.x },
                                    onDragEnd = { scrubX = null },
                                    onDragCancel = { scrubX = null },
                                    onDrag = { change, _ -> scrubX = change.position.x.coerceIn(0f, size.width.toFloat()) },
                                )
                            }
                            .pointerInput(series) {
                                detectTapGestures(onPress = { scrubX = it.x; tryAwaitRelease(); scrubX = null })
                            },
                    ) {
                        fun x(t: Long) = ((t - tStart).toFloat() / span) * size.width
                        fun y(v: Double) = (size.height - ((v - yMin) / (yMax - yMin) * size.height)).toFloat()

                        // Low/high guides.
                        listOf(lo, hi).distinct().forEach { v ->
                            drawLine(grid, Offset(0f, y(v)), Offset(size.width, y(v)), strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                        }

                        for (s in series) {
                            if (s.points.isEmpty()) continue
                            val path = Path()
                            s.points.forEachIndexed { i, (t, v) ->
                                if (i == 0) path.moveTo(x(t), y(v)) else {
                                    path.lineTo(x(t), y(s.points[i - 1].second))
                                    path.lineTo(x(t), y(v))
                                }
                            }
                            // Extend to now: the last price still holds.
                            path.lineTo(x(tEnd), y(s.points.last().second))
                            val isBest = s === best
                            if (isBest && !byStore) {
                                val fill = Path().apply {
                                    addPath(path)
                                    lineTo(x(tEnd), size.height)
                                    lineTo(x(s.points.first().first), size.height)
                                    close()
                                }
                                drawPath(fill, Brush.verticalGradient(listOf(accentFill.copy(alpha = 0.16f), Color.Transparent)))
                            }
                            drawPath(
                                path, s.color,
                                style = Stroke(
                                    width = (if (isBest) 2.2 else 1.6).dp.toPx(),
                                    cap = StrokeCap.Round, join = StrokeJoin.Round,
                                ),
                                alpha = if (byStore && isBest) 0.9f else 1f,
                            )
                        }
                        // Latest point.
                        best.points.lastOrNull()?.let { (_, v) -> drawCircle(ink, 3.5.dp.toPx(), Offset(x(tEnd), y(v))) }

                        // Scrub line.
                        scrubX?.let { sx ->
                            drawLine(muted, Offset(sx, 0f), Offset(sx, size.height), strokeWidth = 1.dp.toPx())
                            val t = tStart + (sx / size.width * span).toLong()
                            valueAt(best.points, t)?.let { v -> drawCircle(ink, 4.dp.toPx(), Offset(sx, y(v))) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(shortDate(context, tStart), style = MaterialTheme.typography.bodySmall, color = P.c.muted, modifier = Modifier.weight(1f))
                        Text("Today", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(P.c.paper).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Range.entries.forEach { r ->
                    val sel = r == range
                    Text(
                        r.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sel) P.c.onAccent else P.c.ink2,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) P.c.ink else Color.Transparent)
                            .clickable { range = r }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (History.stores(item).size > 1) {
                Text(
                    if (byStore) "Best only" else "By store",
                    style = MaterialTheme.typography.labelMedium, color = P.c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { byStore = !byStore }.padding(8.dp),
                )
            }
        }
        if (byStore && storeSeries.isNotEmpty()) {
            Row(
                Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                storeSeries.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(s.color))
                        Spacer(Modifier.width(6.dp))
                        Text(s.name, style = MaterialTheme.typography.bodySmall, color = P.c.ink2)
                    }
                }
            }
        }
    }
}

private fun valueAt(points: List<Pair<Long, Double>>, t: Long): Double? =
    points.lastOrNull { it.first <= t }?.second ?: points.firstOrNull()?.second

/** Big number above the chart: latest best price, or the value under your finger. */
@Composable
private fun ScrubReadout(best: Series, time: Long?, context: android.content.Context) {
    val pt = if (time != null) best.points.lastOrNull { it.first <= time } else best.points.lastOrNull()
    Row(verticalAlignment = Alignment.Bottom) {
        if (pt != null) {
            PriceText(pt.second, MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(8.dp))
            Text(
                if (time == null) "now" else "on ${shortDate(context, pt.first)}",
                style = MaterialTheme.typography.bodySmall, color = P.c.muted, modifier = Modifier.padding(bottom = 3.dp),
            )
        }
    }
}
