package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.sources.BestBuyCaSource
import com.rinkstream.pricehawk.core.sources.ShopifySource
import com.rinkstream.pricehawk.core.sources.SourceContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** A product to pick while typing. [query] is what gets tracked: brand plus model number when known. */
data class Suggestion(
    val title: String,
    val model: String?,
    val imageUrl: String?,
    val price: Double?,
    val store: String,
) {
    val query: String
        get() {
            val m = model?.trim()?.takeIf { it.isNotEmpty() } ?: return title
            return brand()?.let { "$it $m" } ?: m
        }

    private fun brand(): String? = title.trim().split(' ').firstOrNull()
        ?.trim(',', '-', ':')?.takeIf { w -> w.length > 1 && w.none(Char::isDigit) && !w.equals(model, true) }
}

/** Search-as-you-type: quick lookups at stores that answer fast, without stock or price checks. */
object Suggestions {
    private const val MAX = 8
    private const val LOOKUPS = 6

    suspend fun suggest(text: String, ctx: SourceContext): List<Suggestion> = coroutineScope {
        val typed = Text.tokens(text)
        if (typed.isEmpty() || text.trim().length < 3) return@coroutineScope emptyList()
        val bestBuy = async { withTimeoutOrNull(6_000) { runCatching { BestBuyCaSource.quickSearch(text, ctx, 16) }.getOrNull() }.orEmpty() }
        val shopify = ShopifySource.BUILT_IN.map { s ->
            async { withTimeoutOrNull(5_000) { runCatching { s.search(text, ctx) }.getOrNull() }.orEmpty() }
        }
        val bb = rank(bestBuy.await(), typed).take(MAX)
        // Best Buy titles often leave the model number out; look it up for the top results.
        val bbModels = bb.take(LOOKUPS).map { l ->
            async { l.url to (l.modelNumber ?: withTimeoutOrNull(4_000) { BestBuyCaSource.modelNumber(l, ctx) }) }
        }.awaitAll().toMap()
        val others = rank(shopify.awaitAll().flatten(), typed)
        val all = bb.map { it.copy(modelNumber = bbModels[it.url] ?: it.modelNumber) } + others
        all.map { l -> Suggestion(l.title, l.modelNumber ?: modelIn(l.title, typed), l.imageUrl, l.price, l.retailer) }
            .distinctBy { it.title.lowercase().filter(Char::isLetterOrDigit) }
            .distinctBy { (it.model ?: it.title).lowercase().filter(Char::isLetterOrDigit) }
            .take(MAX)
    }

    /** Keeps results that fit what was typed (the last word may be half typed) and aren't accessories. */
    fun rank(listings: List<Listing>, typed: List<String>): List<Listing> {
        val typedSet = typed.toSet()
        val excludes = TrackedItem.DEFAULT_EXCLUDES.map { Text.tokens(it) }
            .filter { phrase -> phrase.none { it in typedSet } }
        return listings.mapNotNull { l ->
            val titleToks = Text.tokens(l.title)
            val toks = titleToks + Text.tokens(l.modelNumber.orEmpty())
            if (Accessories.looksLikeAccessory(titleToks, typedSet)) return@mapNotNull null
            // Skip refurbished, open-box and used units: pick the product, not an offer.
            if (excludes.any { phrase -> titleToks.windowed(phrase.size).any { it == phrase } }) return@mapNotNull null
            val joined = HashSet(toks).apply { for (i in 0 until toks.size - 1) add(toks[i] + toks[i + 1]) }
            fun found(t: String) = joined.any { it.startsWith(t) || (t.length >= 4 && it.contains(t)) }
            // Every model-number word typed must be there; ES601C is not ES501C.
            if (typed.any { t -> t.any(Char::isDigit) && !found(t) }) return@mapNotNull null
            val hits = typed.count(::found)
            if (hits * 2 < typed.size) return@mapNotNull null
            l to hits
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** A model number in the title that starts with a typed word, like ES601C for "es601". */
    fun modelIn(title: String, typed: List<String>): String? {
        val words = title.split(Regex("[\\s,()/]+")).map { it.trim('-', '.', ':') }
        return words.firstOrNull { w ->
            w.length >= 4 && w.any(Char::isDigit) && w.any(Char::isLetter) &&
                typed.any { t -> t.any(Char::isDigit) && (Text.tokens(w) + Text.tokens(w).joinToString("")).any { it.startsWith(t) } }
        }
    }
}
