package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import java.util.Locale

enum class AlertKind { PRICE_DROP, TARGET_REACHED, BACK_IN_STOCK, DEAL_POSTED }

data class Alert(val kind: AlertKind, val itemId: String, val title: String, val text: String, val url: String?)

object Alerts {
    fun money(v: Double): String = String.format(Locale.CANADA, "$%,.2f", v)

    /** Compares the best buyable all-in price before and after a check. */
    fun evaluate(before: TrackedItem, after: TrackedItem, settings: UserSettings): List<Alert> {
        val alerts = mutableListOf<Alert>()
        // New RedFlagDeals threads (not on the first check: those are old news).
        if (settings.rfdAlerts && before.lastChecked != null) {
            val known = before.deals.map { it.url.substringBefore('&') }.toSet()
            after.deals.filter { it.url.substringBefore('&') !in known && after.lastChecked!! - it.published < 3 * 24 * 3600_000L }
                .take(1).forEach { d ->
                    alerts += Alert(AlertKind.DEAL_POSTED, after.id, "Deal posted: ${before.query}", d.title, d.url)
                }
        }
        val newBest = after.bestInStock ?: return alerts
        val oldBest = before.bestInStock
        val name = before.query
        val newTotal = newBest.totalCad
        val where = buildString {
            append(newBest.listing.retailer)
            newBest.listing.stockNote?.let { append(" · ").append(it) }
        }
        // First check ever: no alert, there's nothing to compare against (unless the target is already met).
        val firstCheck = before.lastChecked == null

        val target = after.targetPriceCad
        if (target != null && newTotal <= target && (firstCheck || oldBest == null || oldBest.totalCad > target)) {
            alerts += Alert(
                AlertKind.TARGET_REACHED, after.id, "$name: ${money(newTotal)} all-in",
                "At or below your target of ${money(target)} at $where.", newBest.listing.url,
            )
        }

        if (!firstCheck && oldBest != null && newTotal < oldBest.totalCad) {
            val drop = oldBest.totalCad - newTotal
            val pct = drop / oldBest.totalCad * 100
            if (drop >= settings.minDropCad && pct >= settings.minDropPct && alerts.none { it.kind != AlertKind.DEAL_POSTED }) {
                alerts += Alert(
                    AlertKind.PRICE_DROP, after.id, "Price drop: $name",
                    "${money(newTotal)} all-in at $where (was ${money(oldBest.totalCad)}, down ${money(drop)}).",
                    newBest.listing.url,
                )
            }
        }

        if (!firstCheck && oldBest == null && before.listings.isNotEmpty() && settings.notifyBackInStock && alerts.none { it.kind != AlertKind.DEAL_POSTED }) {
            alerts += Alert(
                AlertKind.BACK_IN_STOCK, after.id, "Back in stock: $name",
                "${money(newTotal)} all-in at $where.", newBest.listing.url,
            )
        }
        return alerts
    }
}
