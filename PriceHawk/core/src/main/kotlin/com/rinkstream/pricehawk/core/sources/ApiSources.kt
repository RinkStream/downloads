package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.Text
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * Any store built on Shopify answers /search/suggest.json with products, prices and
 * availability. The Brick and Leon's (appliances, electronics) work this way; users can add others.
 */
class ShopifySource(private val domain: String, override val displayName: String) : PriceSource {
    override val id = "shopify:" + domain.removePrefix("www.")
    override val country = Country.CA
    private val base = "https://" + domain.removePrefix("https://").removePrefix("http://").trimEnd('/')

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val first = parse(ctx.http.get(url(query), json = true))
        if (first.isNotEmpty()) return first
        // Shopify's search wants every word in the title; retry with just the model number.
        val model = Text.tokens(query).filter { t -> t.any(Char::isDigit) && t.any(Char::isLetter) }.maxByOrNull { it.length }
        return if (model != null && model != query.trim().lowercase()) parse(ctx.http.get(url(model), json = true)) else first
    }

    private fun url(q: String) = "$base/search/suggest.json?q=${q.urlEncode()}" +
        "&resources%5Btype%5D=product&resources%5Blimit%5D=10&resources%5Boptions%5D%5Bunavailable_products%5D=last"

    fun parse(body: String): List<Listing> {
        val root = lenientJson.parseToJsonElement(body).jsonObject
        val products = ((root["resources"] as? JsonObject)?.get("results") as? JsonObject)?.get("products") as? JsonArray
            ?: return emptyList()
        return products.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            val title = p.str("title") ?: return@mapNotNull null
            val price = p.num("price") ?: p.num("price_min") ?: return@mapNotNull null
            if (price <= 0) return@mapNotNull null
            val tags = (p["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            // Leon's/The Brick put the manufacturer model in a "vsn:" tag.
            val model = tags.firstOrNull { it.startsWith("vsn:", true) }?.substringAfter(':')
            val available = p.bool("available")
            Listing(
                sourceId = id,
                retailer = displayName,
                title = title,
                url = absoluteUrl(base, p.str("url")?.substringBefore('?'))!!,
                price = price,
                currency = Currency.CAD,
                shipsFrom = Country.CA,
                stockStatus = when (available) {
                    true -> if (tags.any { it.equals("pickup-only", true) }) StockStatus.LIMITED else StockStatus.IN_STOCK
                    false -> StockStatus.OUT_OF_STOCK
                    null -> StockStatus.UNKNOWN
                },
                stockNote = if (tags.any { it.equals("pickup-only", true) }) "Store pickup only" else null,
                imageUrl = p.str("image") ?: (p["featured_image"] as? JsonObject)?.str("url"),
                modelNumber = model,
            )
        }
    }

    companion object {
        val BUILT_IN = listOf(
            ShopifySource("www.thebrick.com", "The Brick"),
            ShopifySource("www.leons.ca", "Leon's"),
        )

        fun custom(domain: String): ShopifySource {
            val host = domain.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
            val name = host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
            return ShopifySource(host, name)
        }
    }
}

/** Google Shopping through Serper.dev (2,500 free searches when you sign up). */
class SerperShoppingSource private constructor(
    override val id: String,
    override val displayName: String,
    override val country: Country,
    private val gl: String,
    private val currency: Currency,
) : PriceSource {
    override fun isConfigured(settings: UserSettings) = settings.serperKey.isNotBlank()

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val key = ctx.settings.serperKey.trim()
        if (key.isEmpty()) return emptyList()
        val payload = buildJsonObject {
            put("q", query); put("gl", gl); put("hl", "en"); put("num", 40)
        }.toString()
        val request = Request.Builder().url("https://google.serper.dev/shopping")
            .header("X-API-KEY", key)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val body = withContext(Dispatchers.IO) {
            ctx.http.client.newCall(request).execute().use { r ->
                if (r.code == 401 || r.code == 403) throw IOException("Serper key was rejected.")
                if (!r.isSuccessful) throw HttpException(r.code, "Serper error (HTTP ${r.code}).")
                r.body?.string().orEmpty()
            }
        }
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val root = lenientJson.parseToJsonElement(body).jsonObject
        val results = root["shopping"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            val title = r.str("title") ?: return@mapNotNull null
            val price = Text.parsePrice(r.str("price")) ?: return@mapNotNull null
            val link = r.str("link") ?: return@mapNotNull null
            val store = r.str("source") ?: "Google Shopping"
            if (store.contains("ebay", true) && title.contains("used", true)) return@mapNotNull null
            val delivery = r.str("delivery")
            Listing(
                sourceId = id,
                retailer = if (country == Country.US) "$store (US)" else store,
                title = title,
                url = link,
                price = price,
                currency = currency,
                shipsFrom = country,
                shippingCost = when {
                    delivery == null -> null
                    delivery.contains("free", true) -> 0.0
                    else -> Text.parsePrice(delivery)
                },
                stockStatus = StockStatus.IN_STOCK,
                stockNote = if (country == Country.US) "Check that it ships to Canada" else null,
                imageUrl = r.str("imageUrl"),
            )
        }
    }

    companion object {
        val CA = SerperShoppingSource("serper_ca", "Google Shopping via Serper (Canada)", Country.CA, "ca", Currency.CAD)
        val US = SerperShoppingSource("serper_us", "Google Shopping via Serper (US)", Country.US, "us", Currency.USD)
    }
}

/** eBay's official Browse API: new, buy-it-now listings that deliver to Canada. Free developer keys. */
object EbaySource : PriceSource {
    override val id = "ebay"
    override val displayName = "eBay"
    override val country = Country.CA
    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenFor: String? = null
    private var tokenExpires = 0L

    override fun isConfigured(settings: UserSettings) =
        settings.ebayClientId.isNotBlank() && settings.ebayClientSecret.isNotBlank()

    private suspend fun token(ctx: SourceContext): String = tokenLock.withLock {
        val id = ctx.settings.ebayClientId.trim()
        val secret = ctx.settings.ebayClientSecret.trim()
        val now = System.currentTimeMillis()
        token?.let { if (tokenFor == id && now < tokenExpires) return it }
        val basic = Base64.getEncoder().encodeToString("$id:$secret".toByteArray())
        val request = Request.Builder().url("https://api.ebay.com/identity/v1/oauth2/token")
            .header("Authorization", "Basic $basic")
            .post(
                FormBody.Builder()
                    .add("grant_type", "client_credentials")
                    .add("scope", "https://api.ebay.com/oauth/api_scope")
                    .build(),
            ).build()
        val body = withContext(Dispatchers.IO) {
            ctx.http.client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw IOException("eBay keys were rejected (HTTP ${r.code}).")
                r.body?.string().orEmpty()
            }
        }
        val obj = lenientJson.parseToJsonElement(body).jsonObject
        val t = obj.str("access_token") ?: throw IOException("eBay sign-in failed.")
        token = t
        tokenFor = id
        tokenExpires = now + ((obj.num("expires_in") ?: 7200.0).toLong() - 300) * 1000
        t
    }

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val t = token(ctx)
        val postal = ctx.settings.postalCode.replace(" ", "").uppercase()
        val url = "https://api.ebay.com/buy/browse/v1/item_summary/search?q=${query.urlEncode()}&limit=50" +
            "&filter=${"conditionIds:{1000},buyingOptions:{FIXED_PRICE},deliveryCountry:CA".urlEncode()}"
        val ctxHeader = "contextualLocation=" + "country=CA${if (postal.isNotEmpty()) ",zip=$postal" else ""}".urlEncode()
        val body = ctx.http.get(
            url,
            headers = mapOf(
                "Authorization" to "Bearer $t",
                "X-EBAY-C-MARKETPLACE-ID" to "EBAY_CA",
                "X-EBAY-C-ENDUSERCTX" to ctxHeader,
            ),
            json = true,
        )
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val root = lenientJson.parseToJsonElement(body).jsonObject
        val items = root["itemSummaries"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val it = el as? JsonObject ?: return@mapNotNull null
            val title = it.str("title") ?: return@mapNotNull null
            val priceObj = it["price"] as? JsonObject ?: return@mapNotNull null
            val currency = when (priceObj.str("currency")) {
                "CAD" -> Currency.CAD
                "USD" -> Currency.USD
                else -> return@mapNotNull null
            }
            val price = priceObj.num("value") ?: return@mapNotNull null
            val from = when ((it["itemLocation"] as? JsonObject)?.str("country")) {
                "CA" -> Country.CA
                "US" -> Country.US
                else -> return@mapNotNull null // overseas sellers: slow and unpredictable import costs
            }
            val ship = (it["shippingOptions"] as? JsonArray)?.firstOrNull()?.let { o ->
                ((o as? JsonObject)?.get("shippingCost") as? JsonObject)?.let { c ->
                    val v = c.num("value")
                    if (v != null && c.str("currency") != priceObj.str("currency")) null else v
                }
            }
            val seller = (it["seller"] as? JsonObject)?.str("username")
            Listing(
                sourceId = id,
                retailer = if (seller != null) "eBay · $seller" else "eBay",
                title = title,
                url = it.str("itemWebUrl") ?: return@mapNotNull null,
                price = price,
                currency = currency,
                shipsFrom = from,
                shippingCost = ship,
                stockStatus = StockStatus.IN_STOCK,
                imageUrl = (it["image"] as? JsonObject)?.str("imageUrl"),
            )
        }
    }
}
