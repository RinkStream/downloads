package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.PricePoint
import com.rinkstream.pricehawk.core.model.TrackedItem

/** Summary of an item's price history, for the chart and labels. */
data class HistoryStats(
    val low: Double,
    val high: Double,
    val average: Double,
    val lowTime: Long,
    val current: Double?,
    /** Current price equals the lowest seen in the whole history (and there's more than one price). */
    val isAllTimeLow: Boolean,
    val lowest30d: Double?,
)

/** A moment the best price changed. */
data class PriceEvent(val time: Long, val from: Double?, val to: Double?, val retailer: String?)

object History {
    const val DAY = 24L * 3600 * 1000

    fun points(item: TrackedItem, sinceMs: Long? = null): List<PricePoint> =
        item.history.filter { it.bestCad != null && (sinceMs == null || it.time >= sinceMs) }

    fun stats(item: TrackedItem, now: Long = System.currentTimeMillis()): HistoryStats? {
        val pts = points(item)
        if (pts.isEmpty()) return null
        val values = pts.map { it.bestCad!! }
        val low = values.min()
        val lowPoint = pts.first { it.bestCad == low }
        val current = item.bestInStock?.totalCad
        val distinct = values.distinct().size
        val recent = pts.filter { it.time >= now - 30 * DAY }.map { it.bestCad!! }
        return HistoryStats(
            low = low,
            high = values.max(),
            average = timeWeightedAverage(pts, now),
            lowTime = lowPoint.time,
            current = current,
            isAllTimeLow = current != null && distinct > 1 && current <= low + 0.005,
            lowest30d = recent.minOrNull(),
        )
    }

    /** Average weighted by how long each price lasted, so frequent checks don't skew it. */
    private fun timeWeightedAverage(pts: List<PricePoint>, now: Long): Double {
        if (pts.size == 1) return pts[0].bestCad!!
        var total = 0.0
        var weight = 0.0
        for (i in pts.indices) {
            val end = if (i + 1 < pts.size) pts[i + 1].time else now
            val w = (end - pts[i].time).coerceAtLeast(1).toDouble()
            total += pts[i].bestCad!! * w
            weight += w
        }
        return total / weight
    }

    /** Price changes, newest first. */
    fun events(item: TrackedItem): List<PriceEvent> {
        val out = mutableListOf<PriceEvent>()
        var prev: PricePoint? = null
        for (p in item.history) {
            val before = prev
            if (before == null) {
                if (p.bestCad != null) out += PriceEvent(p.time, null, p.bestCad, p.retailer)
            } else if (!same(before.bestCad, p.bestCad)) {
                out += PriceEvent(p.time, before.bestCad, p.bestCad, p.retailer)
            }
            prev = p
        }
        return out.reversed()
    }

    /** Stores in the history, cheapest-ever first. */
    fun stores(item: TrackedItem): List<String> =
        item.history.flatMap { it.stores.entries }.groupBy({ it.key }, { it.value })
            .entries.sortedBy { it.value.min() }.map { it.key }

    private fun same(a: Double?, b: Double?) = if (a == null || b == null) a == b else kotlin.math.abs(a - b) < 0.005
}
