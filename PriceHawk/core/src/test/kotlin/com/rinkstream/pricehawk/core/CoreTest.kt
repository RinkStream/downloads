package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.DutyCategory
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.Province
import com.rinkstream.pricehawk.core.model.StockStatus
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.sources.AmazonSource
import com.rinkstream.pricehawk.core.sources.BestBuyCaSource
import com.rinkstream.pricehawk.core.sources.GoogleShoppingSource
import com.rinkstream.pricehawk.core.sources.MemoryExpressSource
import com.rinkstream.pricehawk.core.sources.NeweggSource
import com.rinkstream.pricehawk.core.sources.ProductPageSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LandedCostTest {
    private val item = TrackedItem(id = "1", query = "Intel 14600K")

    private fun listing(price: Double, cur: Currency, from: Country, ship: Double? = 0.0, retailer: String = "Shop") =
        Listing("t", retailer, "Intel Core i5-14600K", "https://x/$price", price, cur, from, ship, StockStatus.IN_STOCK)

    @Test fun canadianStoreAddsHst() {
        val c = LandedCostCalculator(UserSettings(province = Province.ON), 1.40)
            .breakdown(listing(300.0, Currency.CAD, Country.CA, 10.0), item)
        assertEquals(40.30, c.taxCad)
        assertEquals(350.30, c.totalCad)
        assertEquals(0.0, c.dutyCad)
    }

    @Test fun quebecAddsGstAndQst() {
        val c = LandedCostCalculator(UserSettings(province = Province.QC), 1.40)
            .breakdown(listing(200.0, Currency.CAD, Country.CA, 0.0), item)
        assertEquals(229.95, c.totalCad)
    }

    @Test fun usStoreConvertsAndAddsImportCosts() {
        val s = UserSettings(province = Province.ON, cardFxFeePct = 2.5, courierBrokerageCad = 20.0)
        val c = LandedCostCalculator(s, 1.40).breakdown(listing(200.0, Currency.USD, Country.US, 20.0), item)
        // 200 USD = 280 CAD, shipping 28, fx fee 2.5% of 308 = 7.70
        assertEquals(280.0, c.itemCad)
        assertEquals(28.0, c.shippingCad)
        assertEquals(7.70, c.fxFeeCad)
        assertEquals(0.0, c.dutyCad) // electronics: 0% duty
        // HST 13% on value (280 + its share of fee 7.0) + shipping 28 = 315 -> 40.95
        assertEquals(40.95, c.taxCad)
        assertEquals(20.0, c.brokerageCad)
        assertEquals(376.65, c.totalCad)
    }

    @Test fun dutyAppliesToNonCusmaAppliances() {
        val appliance = item.copy(dutyCategory = DutyCategory.APPLIANCES)
        val c = LandedCostCalculator(UserSettings(cardFxFeePct = 0.0), 1.0)
            .breakdown(listing(500.0, Currency.USD, Country.US, 0.0), appliance)
        assertEquals(30.0, c.dutyCad)
        assertEquals(0.0, LandedCostCalculator(UserSettings(cardFxFeePct = 0.0), 1.0)
            .breakdown(listing(500.0, Currency.USD, Country.US, 0.0), appliance.copy(cusmaOrigin = true)).dutyCad)
    }

    @Test fun smallUsOrdersSkipTaxesAndBrokerage() {
        val c = LandedCostCalculator(UserSettings(cardFxFeePct = 0.0), 1.0)
            .breakdown(listing(30.0, Currency.USD, Country.US, 5.0), item)
        assertEquals(0.0, c.taxCad)
        assertEquals(0.0, c.brokerageCad)
        assertEquals(35.0, c.totalCad)
    }

    @Test fun missingShippingUsesStoreProfile() {
        val calc = LandedCostCalculator(UserSettings(), 1.4)
        val bb = calc.breakdown(listing(300.0, Currency.CAD, Country.CA, null, "Best Buy"), item)
        assertEquals(0.0, bb.shippingCad)
        assertTrue(bb.shippingEstimated)
        val unknown = calc.breakdown(listing(300.0, Currency.CAD, Country.CA, null, "Random Shop"), item)
        assertEquals(12.0, unknown.shippingCad)
    }

    @Test fun amazonImportChargesAreNotTaxedTwice() {
        val l = listing(200.0, Currency.USD, Country.US, 60.0, "Amazon.com").copy(importFeesIncluded = true, dutiesPrepaid = true)
        val c = LandedCostCalculator(UserSettings(cardFxFeePct = 0.0), 1.0).breakdown(l, item)
        assertEquals(260.0, c.totalCad)
    }
}

class MatchingTest {
    @Test fun modelNumbersMustMatchExactly() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Intel 14600K"))
        assertTrue(m.matches("Intel Core i5-14600K Desktop Processor 14 cores"))
        assertFalse(m.matches("Intel Core i5-14600KF Desktop Processor"))
        assertFalse(m.matches("Intel Core i5-13600K"))
    }

    @Test fun splitModelNumbersAndAccents() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601C"))
        assertTrue(m.matches("Ninja Luxe Café Premier Series ES601C Espresso Machine"))
        assertTrue(m.matches("NINJA Luxe Cafe ES 601C"))
        assertFalse(m.matches("Ninja Luxe Café ES601 (US)"))
    }

    @Test fun accessoriesAreNotTheProduct() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601"))
        assertFalse(m.matches("Ninja ES601 Accessories Kit"))
        assertFalse(m.matches("Milk Frothing Pitcher for Ninja ES601 Espresso Machine"))
        assertFalse(m.matches("Descaler tablets for Ninja Luxe Café ES601"))
        assertFalse(m.matches("Ninja ES601 Spare Parts"))
        assertTrue(m.matches("Ninja Luxe Café ES601 Espresso Machine with Milk Frother"))
        assertTrue(m.matches("Ninja Luxe Café Premier Series ES601C"))
        assertTrue(TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601 tamper")).matches("Tamper for Ninja ES601"))
        assertFalse(TitleMatcher(TrackedItem(id = "1", query = "Intel 14600K")).matches("Intel Core i5-14600KF"))
        assertFalse(TitleMatcher(TrackedItem(id = "1", query = "Intel 14600")).matches("Intel Core i5-146000"))
    }

    @Test fun excludeWords() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601C"))
        assertFalse(m.matches("Ninja ES601C Espresso Machine (Refurbished)"))
        assertFalse(m.matches("Silicone cover for Ninja ES601C"))
    }

    @Test fun outliersDropped() {
        val item = TrackedItem(id = "1", query = "Ninja ES601C")
        val ls = listOf(899.0, 849.0, 799.0, 39.99).map {
            Listing("t", "S", "Ninja ES601C thing", "u$it", it, Currency.CAD, Country.CA)
        }
        assertEquals(3, PriceChecker.filterListings(item, ls).size)
    }

    @Test fun prices() {
        assertEquals(1299.99, Text.parsePrice("Now $1,299.99"))
        assertEquals(349.0, Text.parsePrice("C$ 349"))
        assertEquals(42.5, Text.parsePrice("42.50"))
    }
}

class AlertsTest {
    private val settings = UserSettings(minDropCad = 5.0)
    private fun item(vararg totals: Pair<Double, StockStatus>, checked: Long? = 1L, target: Double? = null): TrackedItem {
        val calc = LandedCostCalculator(UserSettings(province = Province.AB), 1.0)
        val base = TrackedItem(id = "1", query = "Thing", targetPriceCad = target, lastChecked = checked)
        val ls = totals.map { (p, s) ->
            calc.price(Listing("t", "Shop", "Thing", "u$p", p / 1.05, Currency.CAD, Country.CA, 0.0, s), base)
        }.sortedBy { it.totalCad }
        return base.copy(listings = ls)
    }

    @Test fun dropAlert() {
        val a = Alerts.evaluate(item(100.0 to StockStatus.IN_STOCK), item(90.0 to StockStatus.IN_STOCK), settings)
        assertEquals(AlertKind.PRICE_DROP, a.single().kind)
    }

    @Test fun smallDropIgnored() {
        assertTrue(Alerts.evaluate(item(100.0 to StockStatus.IN_STOCK), item(98.0 to StockStatus.IN_STOCK), settings).isEmpty())
    }

    @Test fun outOfStockDealsDoNotAlert() {
        val after = item(50.0 to StockStatus.OUT_OF_STOCK, 100.0 to StockStatus.IN_STOCK)
        assertTrue(Alerts.evaluate(item(100.0 to StockStatus.IN_STOCK), after, settings).isEmpty())
    }

    @Test fun backInStock() {
        val a = Alerts.evaluate(item(100.0 to StockStatus.OUT_OF_STOCK), item(100.0 to StockStatus.IN_STOCK), settings)
        assertEquals(AlertKind.BACK_IN_STOCK, a.single().kind)
    }

    @Test fun targetOnFirstCheck() {
        val a = Alerts.evaluate(item(checked = null, target = 95.0), item(90.0 to StockStatus.IN_STOCK, target = 95.0), settings)
        assertEquals(AlertKind.TARGET_REACHED, a.single().kind)
    }
}

class ParserTest {
    @Test fun bestBuySearchAndStock() {
        val ls = BestBuyCaSource.parseSearch(
            """{"products":[{"sku":"17269999","name":"Intel Core i5-14600K","salePrice":299.99,"regularPrice":399.99,
              "productUrl":"/en-ca/product/intel-core-i5-14600k/17269999","thumbnailImage":"https://img/x.jpg"}]}"""
        )
        assertEquals(299.99, ls.single().price)
        assertEquals("https://www.bestbuy.ca/en-ca/product/intel-core-i5-14600k/17269999", ls.single().url)
        val stock = BestBuyCaSource.parseAvailability(
            """{"availabilities":[{"sku":"17269999","shipping":{"status":"InStock","purchasable":true,"quantityRemaining":3},
              "pickup":{"locations":[{"quantityOnHand":2},{"quantityOnHand":4}]}}]}"""
        )
        val s = stock.getValue("17269999")
        assertEquals(StockStatus.LIMITED, s.status)
        assertEquals("3 online, 6 in nearby stores", s.note)
    }

    @Test fun newegg() {
        val html = """<div class="item-cell"><div class="item-container">
            <a class="item-img" href="https://www.newegg.ca/p/N82E1"><img src="https://c1.neweggimages.com/a.jpg"></a>
            <a class="item-title" href="https://www.newegg.ca/p/N82E1?Item=1">Intel Core i5-14600K - Core i5 14th Gen</a>
            <ul class="price"><li class="price-current">$<strong>319</strong><sup>.99</sup></li><li class="price-ship">Free Shipping</li></ul>
            </div></div>"""
        val l = NeweggSource.CA.parse(html).single()
        assertEquals(319.99, l.price)
        assertEquals(0.0, l.shippingCost)
        assertEquals("https://www.newegg.ca/p/N82E1", l.url)
    }

    @Test fun amazon() {
        val html = """<div data-component-type="s-search-result" data-asin="B0CGJ41C9W">
            <img class="s-image" src="https://m.media-amazon.com/x.jpg"><h2><span>Intel Core i5-14600K</span></h2>
            <span class="a-price"><span class="a-offscreen">$289.00</span></span> Only 2 left in stock. FREE delivery Tue</div>"""
        val l = AmazonSource.CA.parse(html).single()
        assertEquals(289.0, l.price)
        assertEquals(2, l.stockCount)
        assertEquals("https://www.amazon.ca/dp/B0CGJ41C9W", l.url)
    }

    @Test fun genericCards() {
        val html = """<ul>
            <li><div class="card"><a href="/Products/MX00126789"><img src="https://x/a.jpg" alt="Intel Core i5-14600K Processor"></a>
              <div class="c-shca-icon-item__body-name"><a href="/Products/MX00126789">Intel Core i5-14600K Processor, 3.5GHz</a></div>
              <div class="c-shca-icon-item__summary-list"><span>$299.99</span></div><div>In Stock</div></div></li>
            <li><div><a href="/Products/MX00126790">AMD Ryzen 7 7700X</a><span class="price">$349.99</span> Out of Stock</div></li>
          </ul>"""
        val ls = com.rinkstream.pricehawk.core.sources.parseCards(html, "https://www.memoryexpress.com", Regex("/Products/MX"), MemoryExpressSource)
        assertEquals(2, ls.size)
        assertEquals(299.99, ls[0].price)
        assertEquals("Intel Core i5-14600K Processor, 3.5GHz", ls[0].title)
        assertEquals(StockStatus.IN_STOCK, ls[0].stockStatus)
        assertEquals(StockStatus.OUT_OF_STOCK, ls[1].stockStatus)
    }

    @Test fun jsonLdProductPage() {
        val html = """<html><head><script type="application/ld+json">
            {"@context":"https://schema.org","@graph":[{"@type":"WebPage"},{"@type":"Product","name":"Ninja Luxe Café ES601C",
             "image":["https://x/1.jpg"],"offers":{"@type":"Offer","price":"749.99","priceCurrency":"CAD",
             "availability":"https://schema.org/InStock"}}]}</script></head></html>"""
        val l = assertNotNull(ProductPageSource.parse(html, "https://www.walmart.ca/en/ip/ninja/123"))
        assertEquals(749.99, l.price)
        assertEquals("Walmart", l.retailer)
        assertEquals(StockStatus.IN_STOCK, l.stockStatus)
        assertEquals(Currency.CAD, l.currency)
    }

    @Test fun serpApi() {
        val body = """{"shopping_results":[{"title":"Ninja ES601C","source":"Costco","extracted_price":699.99,
            "link":"https://costco.ca/x","delivery":"Free delivery"},
            {"title":"Ninja ES601C","source":"eBay","extracted_price":400,"link":"https://ebay/x","second_hand_condition":"used"}]}"""
        val l = GoogleShoppingSource.CA.parse(body).single()
        assertEquals("Costco", l.retailer)
        assertEquals(0.0, l.shippingCost)
    }
}

class MatchingRulesTest {
    @Test fun brandOptionalWhenModelPresent() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Intel Core i5-14600K"))
        assertTrue(m.matches("Core™ i5-14600K Processor w/ 14 (6P+8E) Cores"))
        assertFalse(m.matches("Core i5-14600KF Processor"))
    }

    @Test fun modelNumberField() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601C"))
        assertTrue(m.matches("Ninja Luxe Café Premier Series 3-in-1 Espresso Machine", "ES601C"))
        assertFalse(m.matches("Ninja Luxe Café Premier Series 3-in-1 Espresso Machine", "ES501C"))
        val cpu = TitleMatcher(TrackedItem(id = "1", query = "Intel 14600K"))
        assertTrue(cpu.matches("Intel Processor", "BX8071514600K"))
        assertFalse(cpu.matches("Intel Processor", "BX8071514600KF"))
    }

    @Test fun explicitWordsAreStrict() {
        val m = TitleMatcher(TrackedItem(id = "1", query = "x", matchWords = listOf("Intel", "14600K")))
        assertFalse(m.matches("Core i5-14600K"))
    }
}

class MemoryExpressTest {
    @Test fun realCardLayout() {
        val html = """<div class="c-shca-container"><div class="c-shca-icon-item c-shca-icon-item--has-sale">
          <div class="c-shca-icon-item__sale"><a class="c-shca-icon-item__sale-star" href="/Products/MX00127136"><span>$130</span><small>off</small></a></div>
          <div class="c-shca-icon-item__body"><div class="c-shca-icon-item__body-image"><a href="/Products/MX00127136"><img data-lazy-src="https://media.memoryexpress.com/Images/Products/MX00127136/0" alt="Product Image"/></a></div>
          <div class="c-shca-icon-item__body-details"><div class="c-shca-icon-item__body-ref"><span title="735858546881">MX00127136</span></div>
          <div class="c-shca-icon-item__body-name"><a href="/Products/MX00127136"><span class="c-shca-icon-item__body-name-brand"><img src="x" alt="Intel" title="Intel" /></span> Core™ i5-14600K Processor w/ 14 (6P+8E) Cores / 20 Threads, up to 5.3 GHz </a></div></div></div>
          <div class="c-shca-icon-item__summary"><div class="c-shca-icon-item__summary-list"><span>Reg: $429.99</span></div>
          <div class="c-shca-icon-item__summary-prices"><span>$299.99</span></div></div></div></div>"""
        val l = MemoryExpressSource.parse(html).single()
        assertEquals(299.99, l.price)
        assertEquals("https://www.memoryexpress.com/Products/MX00127136", l.url)
        assertTrue(TitleMatcher(TrackedItem(id = "1", query = "Intel Core i5-14600K")).matches(l))
    }
}

class NewSourcesTest {
    @Test fun shopifyUsesVsnTagAsModel() {
        val body = """{"resources":{"results":{"products":[{"available":true,"price":"649.99","title":"Ninja Luxe Café Premier Espresso Machine",
            "url":"/products/ninja-luxe?_pos=1","image":"https://cdn.shopify.com/x.jpg","tags":["vsn:ES601C","sku:123"]}]}}}"""
        val l = com.rinkstream.pricehawk.core.sources.ShopifySource.BUILT_IN[0].parse(body).single()
        assertEquals(649.99, l.price)
        assertEquals("https://www.thebrick.com/products/ninja-luxe", l.url)
        assertTrue(TitleMatcher(TrackedItem(id = "1", query = "Ninja ES601C")).matches(l))
    }

    @Test fun serper() {
        val body = """{"shopping":[{"title":"Ninja ES601C","source":"Walmart.ca","link":"https://walmart.ca/x","price":"$579.00","delivery":"Free delivery","imageUrl":"https://i"}]}"""
        val l = com.rinkstream.pricehawk.core.sources.SerperShoppingSource.CA.parse(body).single()
        assertEquals(579.0, l.price)
        assertEquals(0.0, l.shippingCost)
    }

    @Test fun ebay() {
        val body = """{"itemSummaries":[
            {"title":"Ninja ES601C new","price":{"value":"620.00","currency":"CAD"},"itemWebUrl":"https://ebay.ca/itm/1",
             "itemLocation":{"country":"CA"},"shippingOptions":[{"shippingCost":{"value":"15.00","currency":"CAD"}}],"seller":{"username":"shop1"}},
            {"title":"Ninja ES601C","price":{"value":"300.00","currency":"USD"},"itemWebUrl":"https://ebay.ca/itm/2","itemLocation":{"country":"CN"}}]}"""
        val l = com.rinkstream.pricehawk.core.sources.EbaySource.parse(body).single()
        assertEquals(15.0, l.shippingCost)
        assertEquals("eBay · shop1", l.retailer)
    }

    @Test fun rfdFeedAndMatching() {
        val xml = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom" xmlns:media="http://search.yahoo.com/mrss/">
            <entry><published>2026-12-07T23:33:32-05:00</published><link href="https://forums.redflagdeals.com/viewtopic.php?t=1&amp;p=2"/>
            <title type="html"><![CDATA[[Best Buy] Ninja Luxe Cafe ES601C $549]]></title><media:thumbnail url="https://img/1.jpg"/></entry>
            <entry><published>2026-12-07T20:00:00-05:00</published><link href="https://forums.redflagdeals.com/viewtopic.php?t=3"/>
            <title type="html"><![CDATA[[Amazon.ca] Bosch sander $76]]></title></entry></feed>"""
        val feed = RedFlagDeals.parse(xml)
        assertEquals(2, feed.size)
        assertEquals(549.0, feed[0].price)
        assertEquals("https://img/1.jpg", feed[0].imageUrl)
        val deals = RedFlagDeals.merge(TrackedItem(id = "1", query = "Ninja ES601C"), feed)
        assertEquals(1, deals.size)
    }
}

class HistoryTest {
    @Test fun statsAndEvents() {
        val calc = LandedCostCalculator(UserSettings(province = Province.AB), 1.0)
        val base = TrackedItem(id = "1", query = "x")
        val l = calc.price(Listing("t", "Shop", "x", "u", 90.0 / 1.05, Currency.CAD, Country.CA, 0.0, StockStatus.IN_STOCK), base)
        val item = base.copy(
            listings = listOf(l),
            history = listOf(
                com.rinkstream.pricehawk.core.model.PricePoint(0, 100.0, "A"),
                com.rinkstream.pricehawk.core.model.PricePoint(History.DAY, 100.0, "A"),
                com.rinkstream.pricehawk.core.model.PricePoint(2 * History.DAY, 90.0, "B"),
            ),
        )
        val s = assertNotNull(History.stats(item, now = 3 * History.DAY))
        assertEquals(90.0, s.low)
        assertTrue(s.isAllTimeLow)
        assertEquals((100.0 * 2 + 90.0) / 3, s.average, 0.01)
        val ev = History.events(item)
        assertEquals(2, ev.size)
        assertEquals(100.0, ev[0].from)
        assertEquals(90.0, ev[0].to)
    }
}

class SuggestionsTest {
    private fun l(title: String, model: String? = null) =
        com.rinkstream.pricehawk.core.model.Listing("t", "Best Buy", title, "u/$title", 10.0,
            com.rinkstream.pricehawk.core.model.Currency.CAD, com.rinkstream.pricehawk.core.model.Country.CA, modelNumber = model)

    @Test fun ranksAndDropsAccessories() {
        val typed = Text.tokens("ninja es60")
        val r = Suggestions.rank(listOf(
            l("Ninja ES601 Accessories Kit"),
            l("Ninja Luxe Café Premier Series Espresso Machine", "ES601C"),
            l("Toaster"),
            l("Refurbished (Excellent) - Ninja Luxe Café", "ES601C"),
            l("Ninja Luxe Café Essential Series, ES501C", "ES501C"),
        ), typed)
        kotlin.test.assertEquals(listOf("Ninja Luxe Café Premier Series Espresso Machine"), r.map { it.title })
    }

    @Test fun queryIsBrandAndModel() {
        kotlin.test.assertEquals("Ninja ES601C", Suggestion("Ninja Luxe Café Premier Series", "ES601C", null, null, "Best Buy").query)
        kotlin.test.assertEquals("ES601C", Suggestions.modelIn("Ninja Luxe Café ES601C Espresso", Text.tokens("ninja es601")))
        val title = "Intel Core i5-14600K Desktop Processor"
        kotlin.test.assertEquals("Intel i5-14600K", Suggestion(title, Suggestions.modelIn(title, Text.tokens("intel 14600")), null, null, "x").query)
    }
}
