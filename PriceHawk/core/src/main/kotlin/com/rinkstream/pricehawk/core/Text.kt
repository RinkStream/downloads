package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus
import com.rinkstream.pricehawk.core.model.TrackedItem
import java.text.Normalizer

object Text {
    private val PRICE = Regex("""(?:C\$|CA\$|CAD|US\$|USD|\$)\s*([0-9]{1,3}(?:[,\s][0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)""")
    private val BARE_NUMBER = Regex("""[0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?""")

    /** First money amount in text such as "$1,299.99", "CAD 349", or plain "349.00". */
    fun parsePrice(text: String?): Double? {
        if (text.isNullOrBlank()) return null
        val t = text.replace(' ', ' ')
        PRICE.find(t)?.let { return it.groupValues[1].replace(",", "").replace(" ", "").toDoubleOrNull() }
        return BARE_NUMBER.find(t)?.value?.replace(",", "")?.toDoubleOrNull()
    }

    /** Every money amount with a currency sign in the text. */
    fun allPrices(text: String): List<Double> =
        PRICE.findAll(text.replace(' ', ' ')).mapNotNull {
            it.groupValues[1].replace(",", "").replace(" ", "").toDoubleOrNull()
        }.toList()

    fun stockFromText(text: String?): StockStatus {
        if (text.isNullOrBlank()) return StockStatus.UNKNOWN
        val t = text.lowercase()
        return when {
            "out of stock" in t || "sold out" in t || "unavailable" in t || "not available" in t ||
                "backorder" in t || "back order" in t || "coming soon" in t || "outofstock" in t ||
                "discontinued" in t -> StockStatus.OUT_OF_STOCK
            "pre-order" in t || "preorder" in t -> StockStatus.PREORDER
            "limited" in t || "only " in t && " left" in t || "low stock" in t || "limitedavailability" in t ->
                StockStatus.LIMITED
            "in stock" in t || "instock" in t || "available" in t || "add to cart" in t || "ships" in t ->
                StockStatus.IN_STOCK
            else -> StockStatus.UNKNOWN
        }
    }

    fun stripAccents(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun tokens(s: String): List<String> =
        stripAccents(s).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
}

/**
 * Decides whether a result is the product being tracked.
 * Words with digits (model numbers like 14600K, ES601C, i5) must all appear. Plain words (brand,
 * product line) only need to half-appear, since stores often drop the brand or show it as a logo.
 * Words typed in "required words" must all appear.
 */
class TitleMatcher(item: TrackedItem) {
    private val strict = item.matchWords.isNotEmpty()
    private val required: List<String> = run {
        val words = item.matchWords.ifEmpty { listOf(item.query) }
        words.flatMap { Text.tokens(it) }.filter { it.length > 1 || it.any(Char::isDigit) }.distinct()
    }
    private val models = required.filter { t -> t.any(Char::isDigit) }
    private val plain = required - models.toSet()
    private val excluded: List<List<String>> = item.excludeWords.map { Text.tokens(it) }.filter { it.isNotEmpty() }

    /** Model-number words of the query, for stores that can look a model number up. */
    val modelTokens: List<String> get() = models

    fun matches(listing: Listing): Boolean = matches(listing.title, listing.modelNumber)

    fun matches(title: String, modelNumber: String? = null): Boolean {
        val titleToks = Text.tokens(title)
        if (titleToks.isEmpty()) return false
        if (excluded.any { phrase -> containsPhrase(titleToks, phrase) }) return false
        val modelToks = Text.tokens(modelNumber.orEmpty())
        val toks = titleToks + modelToks
        // Also accept a model number split in two, like "ES 601C" for "ES601C".
        val set = HashSet<String>(toks)
        for (i in 0 until toks.size - 1) set += toks[i] + toks[i + 1]
        // Part numbers often prefix the model: BX8071514600K is the 14600K.
        for (m in models) if (m.length >= 4 && modelToks.any { it.endsWith(m) }) set += m
        if (strict || models.isEmpty()) return required.all { it in set }
        if (!models.all { it in set }) return false
        return plain.count { it in set } * 2 >= plain.size
    }

    private fun containsPhrase(toks: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > toks.size) return false
        for (i in 0..toks.size - phrase.size) {
            if (phrase.indices.all { toks[i + it] == phrase[it] }) return true
        }
        return false
    }
}
