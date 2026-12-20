package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.Http
import java.net.URLEncoder

class SourceContext(val http: Http, val settings: UserSettings)

/** A store (or price search service) that can be searched for an item. */
interface PriceSource {
    val id: String
    val displayName: String
    val country: Country
    /** True when the source needs something from the user (like an API key) before it can run. */
    fun isConfigured(settings: UserSettings): Boolean = true
    suspend fun search(query: String, ctx: SourceContext): List<com.rinkstream.pricehawk.core.model.Listing>
}

object Sources {
    /** Built-in sources, Canadian first. */
    val all: List<PriceSource> = listOf(
        BestBuyCaSource,
        MemoryExpressSource,
        NeweggSource.CA,
        AmazonSource.CA,
    ) + ShopifySource.BUILT_IN + listOf(
        EbaySource,
        SerperShoppingSource.CA,
        GoogleShoppingSource.CA,
        AmazonSource.US,
        NeweggSource.US,
        SerperShoppingSource.US,
        GoogleShoppingSource.US,
    )

    /** Built-in sources plus the Shopify stores the user added. */
    fun forSettings(settings: com.rinkstream.pricehawk.core.model.UserSettings): List<PriceSource> =
        all + settings.extraShopifyStores.filter { it.isNotBlank() }.map { ShopifySource.custom(it) }
            .filter { custom -> all.none { it.id == custom.id } }

    fun byId(id: String): PriceSource? = all.firstOrNull { it.id == id }
}

internal fun String.urlEncode(): String = URLEncoder.encode(this, "UTF-8")

internal fun absoluteUrl(base: String, href: String?): String? {
    if (href.isNullOrBlank()) return null
    return when {
        href.startsWith("http://") || href.startsWith("https://") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> base.trimEnd('/') + href
        else -> base.trimEnd('/') + "/" + href
    }
}
