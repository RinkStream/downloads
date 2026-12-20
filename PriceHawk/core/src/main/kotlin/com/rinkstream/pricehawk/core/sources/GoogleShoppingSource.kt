package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.Text
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.HttpException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException

/**
 * Google Shopping results through SerpApi (serpapi.com; the free plan allows 250 searches a month).
 * Covers many stores at once: Walmart, Costco, Staples, The Source, Visions, London Drugs and more.
 */
class GoogleShoppingSource private constructor(
    override val id: String,
    override val displayName: String,
    override val country: Country,
    private val gl: String,
    private val location: String,
    private val currency: Currency,
) : PriceSource {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun isConfigured(settings: UserSettings) = settings.serpApiKey.isNotBlank()

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val key = ctx.settings.serpApiKey.trim()
        if (key.isEmpty()) return emptyList()
        val url = "https://serpapi.com/search.json?engine=google_shopping&hl=en&gl=$gl" +
            "&location=${location.urlEncode()}&q=${query.urlEncode()}&api_key=${key.urlEncode()}"
        val body = try {
            ctx.http.get(url, json = true)
        } catch (e: HttpException) {
            throw IOException(if (e.code == 401) "SerpApi key was rejected." else "SerpApi error (HTTP ${e.code}).")
        }
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val root = json.parseToJsonElement(body).jsonObject
        root.str("error")?.let { if (!it.contains("hasn't returned any results", true)) throw IOException("SerpApi: $it") }
        val results = (root["shopping_results"] as? JsonArray).orEmpty() +
            (root["inline_shopping_results"] as? JsonArray).orEmpty()
        return results.mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            if (r.str("second_hand_condition") != null) return@mapNotNull null
            val title = r.str("title") ?: return@mapNotNull null
            val price = r.num("extracted_price") ?: Text.parsePrice(r.str("price")) ?: return@mapNotNull null
            val link = r.str("link") ?: r.str("product_link") ?: return@mapNotNull null
            val store = r.str("source") ?: "Google Shopping"
            val delivery = r.str("delivery") ?: r.str("shipping")
            val shipping = when {
                delivery == null -> null
                delivery.contains("free", true) -> 0.0
                else -> Text.parsePrice(delivery)
            }
            val tagText = listOfNotNull(r.str("tag"), delivery, r.str("extensions")).joinToString(" ")
            Listing(
                sourceId = id,
                retailer = if (country == Country.US) "$store (US)" else store,
                title = title,
                url = link,
                price = price,
                currency = currency,
                shipsFrom = country,
                shippingCost = shipping,
                stockStatus = Text.stockFromText(tagText).let { if (it == StockStatus.UNKNOWN) StockStatus.IN_STOCK else it },
                stockNote = if (country == Country.US) "Check that it ships to Canada" else null,
                imageUrl = r.str("thumbnail"),
            )
        }
    }

    companion object {
        val CA = GoogleShoppingSource("google_ca", "Google Shopping (Canada)", Country.CA, "ca", "Canada", Currency.CAD)
        val US = GoogleShoppingSource("google_us", "Google Shopping (US)", Country.US, "us", "United States", Currency.USD)
    }
}
