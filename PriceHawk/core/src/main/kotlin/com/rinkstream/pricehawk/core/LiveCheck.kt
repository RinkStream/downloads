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
                println("  $mark ${l.currency} ${l.price}  ship=${l.shippingCost}  ${l.stockStatus}${l.stockCount?.let { " ($it)" } ?: ""}  ${l.title.take(80)}")
                println("      ${l.url}")
            }
        }
    }
    if (System.getenv("DUMP_DIR") != null) {
        for (sku in listOf("20136196", "17263628")) {
            println("\n### bestbuy product $sku")
            println(runCatching { http.get("https://www.bestbuy.ca/api/v2/json/product/$sku?lang=en-CA&currentRegion=ON", json = true) }.getOrElse { "ERROR ${it.message}" }.take(3000))
        }
    }
    // Save raw pages so parsers can be fixed when a store changes its site (CI uploads these).
    System.getenv("DUMP_DIR")?.let { dir ->
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val pages = mapOf(
            "bestbuy.json" to ("https://www.bestbuy.ca/api/v2/json/search?lang=en-CA&page=1&pageSize=24&currentRegion=ON&query=$q" to true),
            "newegg_ca.html" to ("https://www.newegg.ca/p/pl?d=$q" to false),
            "amazon_ca.html" to ("https://www.amazon.ca/s?k=$q" to false),
            "canadacomputers.html" to ("https://www.canadacomputers.com/en/search?s=$q" to false),
            "memoryexpress.html" to ("https://www.memoryexpress.com/Search/Products?Search=$q" to false),
            "newegg_com.html" to ("https://www.newegg.com/p/pl?d=$q" to false),
        )
        java.io.File(dir).mkdirs()
        for ((name, spec) in pages) {
            val text = runCatching { http.get(spec.first, json = spec.second) }.getOrElse { "ERROR ${it.javaClass.simpleName}: ${it.message}" }
            java.io.File(dir, query.replace(Regex("[^A-Za-z0-9]+"), "_") + "_" + name).writeText(text)
            println("\n### $name: ${text.length} chars")
            if (spec.second) {
                println(text.substringAfter("\"products\":[").take(2500))
            } else {
                val doc = org.jsoup.Jsoup.parse(text)
                println("title: ${doc.title()}")
                println("text: ${doc.body()?.text()?.take(600)}")
                val classes = doc.select("[class]").flatMap { it.classNames() }.groupingBy { it }.eachCount()
                    .filter { (k, v) -> v in 5..60 && Regex("item|product|price|title|name|card|tile|result", RegexOption.IGNORE_CASE).containsMatchIn(k) }
                println("classes: " + classes.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}=${it.value}" })
                val links = doc.select("a[href]").map { it.attr("href") }.filter { it.length > 25 }.distinct()
                println("links: " + links.take(25).joinToString("  "))
                doc.selectFirst(".product-miniature")?.let { println("CARD: " + it.outerHtml().replace(Regex("\\s+"), " ").take(3500)) }
                val i = text.indexOf("/Products/MX")
                if (i >= 0) println("MX(${Regex("/Products/MX").findAll(text).count()}): " + text.substring((i - 2500).coerceAtLeast(0), (i + 1500).coerceAtMost(text.length)).replace(Regex("\\s+"), " "))
            }
        }
    }
    http.client.dispatcher.executorService.shutdown()
    http.client.connectionPool.evictAll()
}
