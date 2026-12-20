package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.Http
import com.rinkstream.pricehawk.core.sources.SourceContext
import com.rinkstream.pricehawk.core.sources.Sources
import kotlinx.coroutines.runBlocking

/**
 * Diagnostic: searches every store for real and prints what each returned.
 * Usage: gradle -p core run --args="Intel Core i5-14600K"
 */
fun main(args: Array<String>) = runBlocking {
    val query = args.joinToString(" ").ifBlank { "Intel Core i5-14600K" }
    val http = Http()
    val settings = UserSettings(serpApiKey = System.getenv("SERPAPI_KEY").orEmpty())
    val ctx = SourceContext(http, settings)
    val rate = runCatching { FxService(http).fetch() }
        .onFailure { println("FX: failed: ${it.message}") }
        .getOrNull()
    rate?.let { println("FX: 1 USD = ${it.usdCad} CAD (${it.source}, ${it.asOf})") }
    val item = TrackedItem(id = "live", query = query)
    for (src in Sources.all) {
        if (!src.isConfigured(settings)) { println("\n== ${src.displayName}: not configured"); continue }
        val res = runCatching { src.search(query, ctx) }
        println("\n== ${src.displayName}")
        res.onFailure { println("  ERROR: ${it.javaClass.simpleName}: ${it.message}") }
        res.onSuccess { list ->
            val kept = PriceChecker.filterListings(item, list)
            println("  ${list.size} results, ${kept.size} match")
            list.take(8).forEach { l ->
                val mark = if (l in kept) "*" else " "
                println("  $mark ${l.currency} ${l.price}  ship=${l.shippingCost}  ${l.stockStatus}${l.stockCount?.let { " ($it)" } ?: ""}  ${l.title.take(80)}${l.modelNumber?.let { "  [model $it]" } ?: ""}")
                println("      ${l.url}")
            }
        }
    }
    http.client.dispatcher.executorService.shutdown()
    http.client.connectionPool.evictAll()
}
