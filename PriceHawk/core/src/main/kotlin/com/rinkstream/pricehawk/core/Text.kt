package com.rinkstream.pricehawk.core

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

/** Decides whether a result title is the product being tracked. */
class TitleMatcher(item: TrackedItem) {
    private val required: List<String> = run {
        val words = item.matchWords.ifEmpty { listOf(item.query) }
        words.flatMap { Text.tokens(it) }.filter { it.length > 1 || it.any(Char::isDigit) }.distinct()
    }
    private val excluded: List<List<String>> = item.excludeWords.map { Text.tokens(it) }.filter { it.isNotEmpty() }

    fun matches(title: String): Boolean {
        val toks = Text.tokens(title)
        if (toks.isEmpty()) return false
        // Also accept a model number split in two, like "ES 601C" for "ES601C".
        val set = HashSet<String>(toks)
        for (i in 0 until toks.size - 1) set += toks[i] + toks[i + 1]
        if (!required.all { it in set }) return false
        return excluded.none { phrase -> containsPhrase(toks, phrase) }
    }

    private fun containsPhrase(toks: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > toks.size) return false
        for (i in 0..toks.size - phrase.size) {
            if (phrase.indices.all { toks[i + it] == phrase[it] }) return true
        }
        return false
    }
}
