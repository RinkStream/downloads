package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.Text
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** Best Buy Canada's own JSON search, plus its availability service for units left online and in stores. */
object BestBuyCaSource : PriceSource {
    override val id = "bestbuy_ca"
    override val displayName = "Best Buy Canada"
    override val country = Country.CA
    private const val BASE = "https://www.bestbuy.ca"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val listings = withModelNumbers(quickSearch(query, ctx, 24), query, ctx)
        if (listings.isEmpty()) return listings
        val stock = runCatching { availability(listings.map { skuOf(it) }, ctx) }.getOrDefault(emptyMap())
        return listings.map { l ->
            val s = stock[skuOf(l)] ?: return@map l
            l.copy(stockStatus = s.status, stockCount = s.count, stockNote = s.note)
        }
    }

    /** Search results only: no stock or model numbers. Fast enough for search-as-you-type. */
    suspend fun quickSearch(query: String, ctx: SourceContext, size: Int = 12): List<Listing> {
        val url = "$BASE/api/v2/json/search?lang=en-CA&page=1&pageSize=$size&sortBy=relevance&sortDir=desc" +
            "&currentRegion=${ctx.settings.province.name}&query=${query.urlEncode()}"
        return parseSearch(ctx.http.get(url, headers = mapOf("Referer" to "$BASE/en-ca"), json = true))
    }

    /** The manufacturer's model number for a Best Buy listing, from its product page data. */
    suspend fun modelNumber(l: Listing, ctx: SourceContext): String? = runCatching {
        val body = ctx.http.get("$BASE/api/v2/json/product/${skuOf(l)}?lang=en-CA&currentRegion=${ctx.settings.province.name}",
            headers = mapOf("Referer" to "$BASE/en-ca"), json = true)
        json.parseToJsonElement(body).jsonObject.str("modelNumber")
    }.getOrNull()

    /**
     * Search results don't carry model numbers and titles often leave them out
     * ("Ninja Luxe Café Premier Series" is the ES601C), so look them up for results
     * whose title lacks the model number being searched for.
     */
    private suspend fun withModelNumbers(listings: List<Listing>, query: String, ctx: SourceContext): List<Listing> {
        val models = Text.tokens(query).filter { t -> t.any(Char::isDigit) && t.any(Char::isLetter) && t.length >= 4 }
        if (models.isEmpty()) return listings
        val lookups = listings.filter { l -> Text.tokens(l.title).let { toks -> models.any { it !in toks } } }.take(MAX_LOOKUPS)
        val found = coroutineScope {
            lookups.map { l ->
                async { skuOf(l) to modelNumber(l, ctx) }
            }.awaitAll().toMap()
        }
        return listings.map { l -> found[skuOf(l)]?.let { l.copy(modelNumber = it) } ?: l }
    }

    private const val MAX_LOOKUPS = 10

    private fun skuOf(l: Listing): String = l.url.substringAfterLast('/').substringBefore('?').substringBefore('.')

    fun parseSearch(body: String): List<Listing> {
        val root = json.parseToJsonElement(body).jsonObject
        val products = root["products"] as? JsonArray ?: return emptyList()
        return products.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            val name = p.str("name") ?: return@mapNotNull null
            val price = p.num("salePrice") ?: p.num("regularPrice") ?: return@mapNotNull null
            val sku = p.str("sku") ?: return@mapNotNull null
            val path = p.str("productUrl") ?: "/en-ca/product/$sku"
            val seller = (p["seller"] as? JsonObject)?.str("name")
            val marketplace = p.bool("isMarketplace") == true
            Listing(
                sourceId = id,
                retailer = if (marketplace && seller != null) "Best Buy (sold by $seller)" else "Best Buy",
                title = name,
                // The sku must stay the last path segment: availability is matched on it.
                url = absoluteUrl(BASE, path.substringBefore('?'))!!.let { if (it.endsWith("/$sku")) it else "$BASE/en-ca/product/$sku" },
                price = price,
                currency = Currency.CAD,
                shipsFrom = Country.CA,
                imageUrl = p.str("thumbnailImage") ?: p.str("highResImage"),
            )
        }
    }

    data class Stock(val status: StockStatus, val count: Int?, val note: String?)

    private suspend fun availability(skus: List<String>, ctx: SourceContext): Map<String, Stock> {
        val postal = ctx.settings.postalCode.replace(" ", "").take(3).uppercase()
        val url = "$BASE/ecomm-api/availability/products?accept=application%2Fvnd.bestbuy.standardproduct.v1%2Bjson" +
            "&accept-language=en-CA&skus=${skus.joinToString("%7C")}" + if (postal.isNotEmpty()) "&postalCode=$postal" else ""
        return parseAvailability(ctx.http.get(url, headers = mapOf("Referer" to "$BASE/en-ca"), json = true))
    }

    fun parseAvailability(body: String): Map<String, Stock> {
        val root = json.parseToJsonElement(body.trimStart('﻿')).jsonObject
        val arr = root["availabilities"] as? JsonArray ?: return emptyMap()
        return arr.mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val sku = a.str("sku") ?: return@mapNotNull null
            val ship = a["shipping"] as? JsonObject
            val pickup = a["pickup"] as? JsonObject
            val shipStatus = ship?.str("status").orEmpty()
            val shipQty = ship?.num("quantityRemaining")?.toInt()
            val storeQty = (pickup?.get("locations") as? JsonArray)?.sumOf { loc ->
                (loc as? JsonObject)?.num("quantityOnHand")?.toInt() ?: 0
            } ?: 0
            val purchasable = ship?.bool("purchasable") == true
            val status = when {
                purchasable && shipQty != null && shipQty in 1..5 -> StockStatus.LIMITED
                purchasable || shipStatus.equals("InStock", true) -> StockStatus.IN_STOCK
                shipStatus.contains("Preorder", true) -> StockStatus.PREORDER
                shipStatus.contains("Limited", true) -> StockStatus.LIMITED
                shipStatus.isNotEmpty() -> StockStatus.OUT_OF_STOCK
                else -> StockStatus.UNKNOWN
            }
            val note = buildList {
                if (shipQty != null && shipQty > 0) add("$shipQty online")
                if (storeQty > 0) add("$storeQty in nearby stores")
            }.joinToString(", ").ifEmpty { null }
            sku to Stock(status, shipQty?.takeIf { it > 0 }, note)
        }.toMap()
    }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content?.takeIf { it.isNotBlank() }

internal fun JsonObject.num(key: String): Double? {
    val p = this[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.content.replace(",", "").toDoubleOrNull()
}

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
