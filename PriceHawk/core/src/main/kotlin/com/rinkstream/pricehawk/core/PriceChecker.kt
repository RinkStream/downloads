package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.DealPost
import com.rinkstream.pricehawk.core.model.FxRate
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.PricePoint
import com.rinkstream.pricehawk.core.model.PricedListing
import com.rinkstream.pricehawk.core.model.SourceError
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.Http
import com.rinkstream.pricehawk.core.sources.PriceSource
import com.rinkstream.pricehawk.core.sources.ProductPageSource
import com.rinkstream.pricehawk.core.sources.SourceContext
import com.rinkstream.pricehawk.core.sources.Sources
import com.rinkstream.pricehawk.core.sources.str
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** USD→CAD from the Bank of Canada (official daily rate), with a backup source. */
class FxService(private val http: Http) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(): FxRate {
        val now = System.currentTimeMillis()
        runCatching {
            val body = http.get("https://www.bankofcanada.ca/valet/observations/FXUSDCAD/json?recent=1", json = true)
            val obs = (json.parseToJsonElement(body).jsonObject["observations"] as JsonArray).last().jsonObject
            val rate = (obs["FXUSDCAD"] as JsonObject).str("v")!!.toDouble()
            return FxRate(rate, obs.str("d") ?: "", now, "Bank of Canada")
        }
        val body = http.get("https://open.er-api.com/v6/latest/USD", json = true)
        val root = json.parseToJsonElement(body).jsonObject
        val rate = (root["rates"] as JsonObject).str("CAD")!!.toDouble()
        val date = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneId.of("UTC")).format(Instant.ofEpochMilli(now))
        return FxRate(rate, date, now, "open.er-api.com")
    }

    companion object {
        /** Used only if no rate has ever been fetched and there's no manual rate. */
        const val FALLBACK_USD_CAD = 1.38
    }
}

data class CheckResult(val item: TrackedItem, val alerts: List<Alert>)

class PriceChecker(
    private val http: Http,
    /** Fixed sources (tests); normally the sources come from the user's settings. */
    private val sources: List<PriceSource>? = null,
    private val perSourceTimeoutMs: Long = 45_000,
) {
    /** Searches every enabled store for the item and returns it updated with fresh listings and history. */
    suspend fun check(
        item: TrackedItem,
        settings: UserSettings,
        usdCad: Double,
        now: Long = System.currentTimeMillis(),
        dealFeed: List<DealPost>? = null,
    ): CheckResult {
        val ctx = SourceContext(http, settings)
        val active = (sources ?: Sources.forSettings(settings)).filter {
            it.id !in settings.disabledSources && it.isConfigured(settings) &&
                (item.includeUsSellers || it.country == Country.CA)
        }
        val errors = mutableListOf<SourceError>()
        val raw = mutableListOf<Listing>()
        coroutineScope {
            val searches = active.map { src ->
                async { src to runCatching { withTimeout(perSourceTimeoutMs) { src.search(item.query, ctx) } } }
            }
            val pages = item.watchUrls.map { url ->
                async { url to runCatching { withTimeout(perSourceTimeoutMs) { ProductPageSource.fetch(url, ctx) } } }
            }
            for (d in searches) {
                val (src, res) = d.await()
                res.onSuccess { raw += it }
                    .onFailure { errors += SourceError(src.id, src.displayName, describe(it)) }
            }
            for (d in pages) {
                val (url, res) = d.await()
                res.onSuccess { raw += it }
                    .onFailure { errors += SourceError(ProductPageSource.ID, ProductPageSource.storeName(url), describe(it)) }
            }
        }

        // A store that failed this time keeps its last offers for a while, so one hiccup
        // doesn't look like a price jump (and then a false "price drop" when it answers again).
        val failedSources = errors.map { it.sourceId }.toSet() - ProductPageSource.ID
        val failedPages = item.watchUrls.filter { url -> raw.none { it.url == url } }.toSet()
        val carried = item.listings.map { it.listing }.filter { l ->
            now - l.seenAt < STALE_AFTER_MS &&
                (l.sourceId in failedSources || (l.sourceId == ProductPageSource.ID && l.url in failedPages))
        }

        val calc = LandedCostCalculator(settings, usdCad)
        val fresh = raw.map { it.copy(seenAt = now) }
        val priced = filterListings(item, fresh + carried).map { calc.price(it, item) }
            .filter { item.minPriceCad == null || it.cost.itemCad >= item.minPriceCad }
        val sorted = dedupe(priced).sortedBy { it.totalCad }
        val deals = if (dealFeed != null) RedFlagDeals.merge(item, dealFeed) else item.deals
        val updated = item.copy(lastChecked = now, listings = sorted, errors = errors, deals = deals)
        val byStore = sorted.filter { it.listing.stockStatus.buyable }
            .groupBy { it.listing.retailer }.mapValues { (_, v) -> v.minOf { it.totalCad } }
        val point = PricePoint(
            now, updated.bestInStock?.totalCad, updated.bestInStock?.listing?.retailer, updated.cheapestAny?.totalCad, byStore,
        )
        val result = updated.copy(history = (item.history + point).takeLast(MAX_HISTORY))
        return CheckResult(result, Alerts.evaluate(item, result, settings))
    }

    private fun describe(t: Throwable): String = friendlyError(t)

    companion object {
        const val MAX_HISTORY = 2000
        private val AGGREGATORS = listOf("google_", "serper_")
        const val STALE_AFTER_MS = 48L * 3600 * 1000

        fun filterListings(item: TrackedItem, listings: List<Listing>): List<Listing> {
            val matcher = TitleMatcher(item)
            val hidden = item.hiddenUrls.toSet()
            var kept = listings.filter { l ->
                l.url !in hidden && l.price > 0 &&
                    (l.sourceId == ProductPageSource.ID || matcher.matches(l))
            }
            if (item.ignoreOutliers && kept.size >= 3) {
                val prices = kept.map { it.price }.sorted()
                val median = prices[prices.size / 2]
                // Results under 45% of the median are almost always accessories or a different product.
                kept = kept.filter { it.sourceId == ProductPageSource.ID || it.price >= median * 0.45 }
            }
            return kept
        }

        /** The same offer can come from a store directly and via Google Shopping; keep one. */
        fun dedupe(listings: List<PricedListing>): List<PricedListing> {
            val byUrl = listings.distinctBy { it.listing.url }
            fun aggregated(l: PricedListing) = AGGREGATORS.any { l.listing.sourceId.startsWith(it) }
            val direct = byUrl.filterNot(::aggregated)
            val keys = direct.map { key(it.listing) }.toMutableSet()
            // Keep one copy of an offer that several aggregators found.
            return direct + byUrl.filter(::aggregated).filter { keys.add(key(it.listing)) }
        }

        private fun key(l: Listing): String =
            l.retailer.lowercase().split(' ', '.').first() + "|" + "%.2f".format(l.price)
    }
}

/** A short message a person can act on, instead of an exception name. */
fun friendlyError(t: Throwable): String = when (t) {
    is kotlinx.coroutines.TimeoutCancellationException, is java.net.SocketTimeoutException -> "Took too long to answer."
    is java.net.UnknownHostException -> "No internet connection."
    is javax.net.ssl.SSLException, is java.security.cert.CertificateException,
    is java.security.GeneralSecurityException -> "Couldn't make a secure connection."
    is java.net.ConnectException -> "Couldn't connect."
    is kotlinx.serialization.SerializationException -> "Sent something unexpected (the store may have changed its site)."
    else -> t.message?.takeIf { !it.contains("Exception") }?.take(160) ?: "Something went wrong."
}
