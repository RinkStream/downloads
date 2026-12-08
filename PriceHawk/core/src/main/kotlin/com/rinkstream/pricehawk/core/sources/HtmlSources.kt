package com.rinkstream.pricehawk.core.sources

import com.rinkstream.pricehawk.core.Text
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus
import com.rinkstream.pricehawk.core.net.BlockedException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Finds product "cards" on a search results page without relying on exact class names:
 * every link to a product page is walked up to the smallest block that also shows a price.
 * Store-specific selectors are tried first; this is the fallback when a store redesigns.
 */
object HtmlCards {
    data class Card(val element: Element, val link: Element, val url: String)

    fun find(doc: Document, base: String, productHref: Regex): List<Card> {
        val seen = HashSet<String>()
        val cards = mutableListOf<Card>()
        for (a in doc.select("a[href]")) {
            val href = a.attr("href")
            if (!productHref.containsMatchIn(href)) continue
            val url = absoluteUrl(base, href.substringBefore('#'))?.substringBefore('?') ?: continue
            if (url in seen) continue
            var el: Element? = a
            var card: Element? = null
            for (depth in 0 until 8) {
                el = el?.parent() ?: break
                val productLinks = el.select("a[href]").map { it.attr("href") }
                    .filter { productHref.containsMatchIn(it) }
                    .map { absoluteUrl(base, it.substringBefore('#'))?.substringBefore('?') }
                    .toSet()
                if (productLinks.size > 1) break // grew into the whole results list
                if (Text.allPrices(el.text()).isNotEmpty()) { card = el; break }
            }
            if (card != null) {
                seen += url
                cards += Card(card, a, url)
            }
        }
        return cards
    }

    fun title(card: Card): String? {
        val candidates = listOf(
            card.element.selectFirst("[class*=title], [class*=name], h2, h3, h4")?.text(),
            card.element.select("a[href]").map { it.text() }.maxByOrNull { it.length },
            card.link.attr("title"),
            card.element.selectFirst("img[alt]")?.attr("alt"),
        )
        return candidates.firstOrNull { !it.isNullOrBlank() && it.length >= 6 && (Text.allPrices(it).isEmpty() || it.length > 25) }?.trim()
    }

    fun price(card: Element): Double? {
        val priced = card.select("[class*=price], [itemprop=price], [data-price]")
            .firstNotNullOfOrNull { el ->
                el.attr("content").toDoubleOrNull()
                    ?: el.attr("data-price").toDoubleOrNull()
                    ?: Text.allPrices(el.text()).firstOrNull()
            }
        return priced ?: Text.allPrices(card.text()).firstOrNull()
    }

    fun image(card: Element): String? =
        card.selectFirst("img")?.let { img ->
            listOf("src", "data-src", "data-original").map { img.absUrl(it).ifEmpty { img.attr(it) } }
                .firstOrNull { it.startsWith("http") }
        }
}

private fun checkNotBlocked(body: String, store: String) {
    if (body.length < 50_000 && com.rinkstream.pricehawk.core.net.Http.looksBlocked(body)) {
        throw BlockedException("$store showed a bot check instead of results.")
    }
}

/** Newegg search results (newegg.ca or newegg.com). */
class NeweggSource private constructor(
    override val id: String,
    override val displayName: String,
    override val country: Country,
    private val base: String,
    private val currency: Currency,
) : PriceSource {

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val body = ctx.http.get("$base/p/pl?d=${query.urlEncode()}")
        checkNotBlocked(body, displayName)
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val doc = Jsoup.parse(body, base)
        val cells = doc.select("div.item-cell, div.item-container")
        val out = mutableListOf<Listing>()
        val seen = HashSet<String>()
        for (cell in cells) {
            val a = cell.selectFirst("a.item-title") ?: continue
            val url = a.absUrl("href").substringBefore('?').ifEmpty { continue }
            if (!seen.add(url)) continue
            val priceEl = cell.selectFirst("li.price-current, .price-current")
            val price = priceEl?.let {
                val whole = it.selectFirst("strong")?.text()?.replace(",", "")
                val frac = it.selectFirst("sup")?.text()?.trim('.', ' ')
                if (whole != null) "$whole.${frac ?: "00"}".toDoubleOrNull() else Text.parsePrice(it.text())
            } ?: continue
            val shipText = cell.selectFirst("li.price-ship, .price-ship")?.text().orEmpty()
            val shipping = when {
                shipText.contains("free", true) -> 0.0
                else -> Text.parsePrice(shipText)
            }
            val promo = cell.select(".item-promo, .item-flag, .btn-message").text()
            val stock = when {
                promo.contains("out of stock", true) || promo.contains("sold out", true) -> StockStatus.OUT_OF_STOCK
                Regex("""only\s+(\d+)\s+left""", RegexOption.IGNORE_CASE).containsMatchIn(cell.text()) -> StockStatus.LIMITED
                else -> StockStatus.IN_STOCK
            }
            val left = Regex("""only\s+(\d+)\s+left""", RegexOption.IGNORE_CASE).find(cell.text())?.groupValues?.get(1)?.toIntOrNull()
            val seller = cell.selectFirst(".item-sold-by, .item-seller")?.text()
            val usSeller = seller?.contains("united states", true) == true || seller?.contains("ships from us", true) == true
            out += Listing(
                sourceId = id,
                retailer = displayName + (if (country == Country.CA && usSeller) " (US seller)" else ""),
                title = a.text(),
                url = url,
                price = price,
                currency = currency,
                shipsFrom = if (usSeller) Country.US else country,
                shippingCost = shipping,
                stockStatus = stock,
                stockCount = left,
                stockNote = left?.let { "Only $it left" },
                imageUrl = cell.selectFirst("a.item-img img")?.let { it.absUrl("src") },
            )
        }
        return out
    }

    companion object {
        val CA = NeweggSource("newegg_ca", "Newegg.ca", Country.CA, "https://www.newegg.ca", Currency.CAD)
        val US = NeweggSource("newegg_com", "Newegg.com", Country.US, "https://www.newegg.com", Currency.USD)
    }
}

/** Amazon search results. Amazon often answers automated requests with a bot check; that's reported, not hidden. */
class AmazonSource private constructor(
    override val id: String,
    override val displayName: String,
    override val country: Country,
    private val base: String,
    private val currency: Currency,
) : PriceSource {

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val extra = if (country == Country.US) "&language=en_US&currency=USD" else ""
        val body = ctx.http.get("$base/s?k=${query.urlEncode()}$extra")
        if (body.contains("/errors/validateCaptcha") || body.contains("api-services-support@amazon.com")) {
            throw BlockedException("$displayName showed a bot check instead of results.")
        }
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val doc = Jsoup.parse(body, base)
        return doc.select("div[data-component-type=s-search-result]").mapNotNull { r ->
            val asin = r.attr("data-asin").ifEmpty { return@mapNotNull null }
            val title = r.selectFirst("h2")?.text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val price = r.selectFirst(".a-price:not(.a-text-price) .a-offscreen")?.text()?.let(Text::parsePrice)
                ?: return@mapNotNull null
            val text = r.text()
            val left = Regex("""only\s+(\d+)\s+left""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()
            val stock = when {
                left != null -> StockStatus.LIMITED
                text.contains("currently unavailable", true) -> StockStatus.OUT_OF_STOCK
                text.contains("pre-order", true) -> StockStatus.PREORDER
                else -> StockStatus.IN_STOCK
            }
            val shipping = when {
                Regex("""FREE (delivery|shipping)""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> 0.0
                else -> Regex("""\$([0-9]+(?:\.[0-9]{2})?)\s+(?:delivery|shipping)""", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.get(1)?.toDoubleOrNull()
            }
            // amazon.com shows "$X Shipping & Import Charges to Canada" when it ships here, with duties prepaid.
            val importCharges = Regex("""\$([0-9,]+(?:\.[0-9]{2})?)\s+Shipping\s*&\s*Import""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
            if (country == Country.US && text.contains("does not ship to canada", true)) return@mapNotNull null
            Listing(
                sourceId = id,
                retailer = displayName,
                title = title,
                url = "$base/dp/$asin",
                price = price,
                currency = currency,
                shipsFrom = country,
                // Import charges already include duties and taxes: fold them into shipping and mark as prepaid.
                shippingCost = importCharges ?: shipping,
                stockStatus = stock,
                stockCount = left,
                stockNote = left?.let { "Only $it left" },
                imageUrl = r.selectFirst("img.s-image")?.attr("src"),
                dutiesPrepaid = country == Country.US,
                importFeesIncluded = importCharges != null,
            )
        }
    }

    companion object {
        val CA = AmazonSource("amazon_ca", "Amazon.ca", Country.CA, "https://www.amazon.ca", Currency.CAD)
        val US = AmazonSource("amazon_com", "Amazon.com", Country.US, "https://www.amazon.com", Currency.USD)
    }
}

/** Memory Express. */
object MemoryExpressSource : PriceSource {
    override val id = "memoryexpress"
    override val displayName = "Memory Express"
    override val country = Country.CA
    private const val BASE = "https://www.memoryexpress.com"
    private val productHref = Regex("""/Products/MX\d+""", RegexOption.IGNORE_CASE)

    override suspend fun search(query: String, ctx: SourceContext): List<Listing> {
        val body = ctx.http.get("$BASE/Search/Products?Search=${query.urlEncode()}")
        checkNotBlocked(body, displayName)
        return parse(body)
    }

    fun parse(body: String): List<Listing> {
        val doc = Jsoup.parse(body, BASE)
        val cards = doc.select(".c-shca-icon-item, .c-shca-list-item")
        if (cards.isEmpty()) return parseCards(body, BASE, productHref, this)
        return cards.mapNotNull { card ->
            // The "$130 off" badge is not the price.
            card.select("[class*=__sale]").remove()
            val a = card.selectFirst("[class*=body-name] a[href], [class*=__name] a[href]")
                ?: card.select("a[href]").firstOrNull { productHref.containsMatchIn(it.attr("href")) }
                ?: return@mapNotNull null
            val brand = card.selectFirst("[class*=name-brand] img[alt]")?.attr("alt").orEmpty()
            val title = (brand + " " + a.text()).trim().ifEmpty { return@mapNotNull null }
            val priceTexts = card.select("[class*=summary], [class*=price]").map { it.ownText() + " " + it.text() }
            val prices = priceTexts.flatMap { Text.allPrices(it) }.ifEmpty { Text.allPrices(card.text()) }
            val max = prices.maxOrNull() ?: return@mapNotNull null
            // Lowest shown price (the sale price), ignoring small amounts like "save $50".
            val price = prices.filter { it >= max * 0.5 }.min()
            val text = card.text()
            Listing(
                sourceId = id,
                retailer = displayName,
                title = title,
                url = absoluteUrl(BASE, a.attr("href"))!!.substringBefore('?'),
                price = price,
                currency = Currency.CAD,
                shipsFrom = Country.CA,
                stockStatus = Text.stockFromText(text),
                imageUrl = card.selectFirst("img[data-lazy-src]")?.attr("data-lazy-src") ?: HtmlCards.image(card),
            )
        }
    }
}

internal fun parseCards(body: String, base: String, productHref: Regex, source: PriceSource): List<Listing> {
    val doc = Jsoup.parse(body, base)
    return HtmlCards.find(doc, base, productHref).mapNotNull { card ->
        val title = HtmlCards.title(card) ?: return@mapNotNull null
        val price = HtmlCards.price(card.element) ?: return@mapNotNull null
        val text = card.element.text()
        val count = Regex("""(\d+)\s+(?:in stock|available|left)""", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.toIntOrNull()
        Listing(
            sourceId = source.id,
            retailer = source.displayName,
            title = title,
            url = card.url,
            price = price,
            currency = Currency.CAD,
            shipsFrom = Country.CA,
            stockStatus = Text.stockFromText(text),
            stockCount = count,
            stockNote = count?.let { "$it available" },
            imageUrl = HtmlCards.image(card.element),
        )
    }
}
