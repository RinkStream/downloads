package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.Text
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.net.BlockedException
import com.rinkstream.pricehawk.core.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI

/**
 * Reads the price and stock from any store's product page, using the schema.org Product data
 * most stores embed for search engines (Walmart, Costco, Staples, B&H, Visions, Home Depot, ...).
 */
object ProductPageSource {
    const val ID = "watched_page"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetch(url: String, ctx: SourceContext): Listing {
        val body = ctx.http.get(url)
        return parse(body, url) ?: run {
            if (Http.looksBlocked(body)) throw BlockedException("${storeName(url)} showed a bot check.")
            throw IOException("No price found on the page.")
        }
    }

    fun storeName(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty().removePrefix("www.")
        return KNOWN_STORES.entries.firstOrNull { host.endsWith(it.key) }?.value ?: host.ifEmpty { "Store" }
    }

    fun parse(body: String, url: String): Listing? {
        val doc = Jsoup.parse(body, url)
        var name: String? = null
        var price: Double? = null
        var currency: String? = null
        var availability: String? = null
        var image: String? = null

        for (script in doc.select("script[type=application/ld+json]")) {
            val el = runCatching { json.parseToJsonElement(script.data()) }.getOrNull() ?: continue
            val product = findProduct(el) ?: continue
            name = name ?: product.str("name")
            image = image ?: (product["image"]?.let { firstString(it) })
            val offer = product["offers"]?.let { firstOffer(it) }
            if (offer != null && price == null) {
                price = offer.num("price") ?: offer.num("lowPrice")
                    ?: (offer["priceSpecification"] as? JsonObject)?.num("price")
                currency = offer.str("priceCurrency")
                    ?: (offer["priceSpecification"] as? JsonObject)?.str("priceCurrency")
                availability = offer.str("availability")
            }
        }
        // Fall back to Open Graph / microdata price tags.
        fun meta(vararg keys: String) = keys.firstNotNullOfOrNull { k ->
            doc.selectFirst("meta[property=$k], meta[name=$k], meta[itemprop=$k]")?.attr("content")?.takeIf { it.isNotBlank() }
        }
        price = price ?: meta("product:price:amount", "og:price:amount", "price")?.let(Text::parsePrice)
        currency = currency ?: meta("product:price:currency", "og:price:currency", "priceCurrency")
        availability = availability ?: meta("product:availability", "og:availability", "availability")
        name = name ?: meta("og:title") ?: doc.title()
        image = image ?: meta("og:image")
        if (price == null || price <= 0) return null

        val cur = if (currency.equals("USD", true)) Currency.USD else Currency.CAD
        // A USD price means a US store; anything else is treated as shipping within Canada.
        val shipsFrom = if (cur == Currency.USD) Country.US else Country.CA
        val stock = Text.stockFromText(availability)
        return Listing(
            sourceId = ID,
            retailer = storeName(url),
            title = name.orEmpty().trim(),
            url = url,
            price = price,
            currency = cur,
            shipsFrom = shipsFrom,
            stockStatus = stock,
            imageUrl = image,
        )
    }

    private fun findProduct(el: JsonElement): JsonObject? = when (el) {
        is JsonArray -> el.firstNotNullOfOrNull { findProduct(it) }
        is JsonObject -> {
            val type = el["@type"]
            val types = when (type) {
                is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.content }
                is JsonPrimitive -> listOf(type.content)
                else -> emptyList()
            }
            when {
                types.any { it.equals("Product", true) || it.equals("ProductGroup", true) } && el["offers"] != null -> el
                types.any { it.equals("ProductGroup", true) } ->
                    (el["hasVariant"] as? JsonArray)?.firstNotNullOfOrNull { findProduct(it) }
                else -> el["@graph"]?.let { findProduct(it) } ?: el["mainEntity"]?.let { findProduct(it) }
            }
        }
        else -> null
    }

    private fun firstOffer(el: JsonElement): JsonObject? = when (el) {
        is JsonArray -> el.mapNotNull { it as? JsonObject }.let { offers ->
            offers.filter { (it.num("price") ?: 0.0) > 0 }.minByOrNull { it.num("price")!! } ?: offers.firstOrNull()
        }
        is JsonObject -> when {
            el.num("price") != null || el.num("lowPrice") != null -> el
            else -> el["offers"]?.let { firstOffer(it) } ?: el
        }
        else -> null
    }

    private fun firstString(el: JsonElement): String? = when (el) {
        is JsonPrimitive -> el.content
        is JsonArray -> el.firstNotNullOfOrNull { firstString(it) }
        is JsonObject -> el.str("url") ?: el.str("contentUrl")
        else -> null
    }

    private val KNOWN_STORES = mapOf(
        "bestbuy.ca" to "Best Buy", "amazon.ca" to "Amazon.ca", "amazon.com" to "Amazon.com",
        "newegg.ca" to "Newegg.ca", "newegg.com" to "Newegg.com", "canadacomputers.com" to "Canada Computers",
        "memoryexpress.com" to "Memory Express", "walmart.ca" to "Walmart", "walmart.com" to "Walmart.com",
        "costco.ca" to "Costco", "staples.ca" to "Staples", "thesource.ca" to "The Source",
        "visions.ca" to "Visions", "londondrugs.com" to "London Drugs", "homedepot.ca" to "Home Depot",
        "canadiantire.ca" to "Canadian Tire", "bhphotovideo.com" to "B&H", "thebay.com" to "The Bay",
        "ninjakitchen.ca" to "Ninja Kitchen", "sharkninja.ca" to "Ninja Kitchen", "bestbuy.com" to "Best Buy US",
    )
}
