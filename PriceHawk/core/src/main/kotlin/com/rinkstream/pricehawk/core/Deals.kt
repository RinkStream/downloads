package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.DealPost
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.net.Http
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.time.OffsetDateTime

/** RedFlagDeals Hot Deals: Canada's biggest deal forum, read from its public feed. */
object RedFlagDeals {
    const val FEED = "https://forums.redflagdeals.com/feed/forum/9"

    suspend fun fetch(http: Http): List<DealPost> = parse(http.get(FEED))

    fun parse(xml: String): List<DealPost> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        return doc.select("entry").mapNotNull { e ->
            val title = e.selectFirst("title")?.text()?.trim().orEmpty()
            val url = e.selectFirst("link[href]")?.attr("href") ?: return@mapNotNull null
            if (title.isEmpty()) return@mapNotNull null
            val published = runCatching {
                OffsetDateTime.parse(e.selectFirst("published")?.text()?.trim()).toInstant().toEpochMilli()
            }.getOrDefault(0L)
            DealPost(
                title = title,
                url = url,
                published = published,
                imageUrl = e.selectFirst("media|thumbnail")?.attr("url")?.ifEmpty { null },
                price = Text.allPrices(title).lastOrNull(),
            )
        }
    }

    /** Threads about this item, merged with the ones already known (newest first, at most 10). */
    fun merge(item: TrackedItem, feed: List<DealPost>): List<DealPost> {
        val matcher = TitleMatcher(item)
        val found = feed.filter { matcher.matches(it.title.replace(Regex("""^\[[^\]]*\]\s*"""), "")) }
        return (found + item.deals).distinctBy { it.url.substringBefore('&') }.sortedByDescending { it.published }.take(10)
    }
}
