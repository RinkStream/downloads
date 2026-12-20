package com.rinkstream.pricehawk.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Currency { CAD, USD }

@Serializable
enum class Country(val label: String) { CA("Canada"), US("United States") }

@Serializable
enum class StockStatus(val label: String) {
    IN_STOCK("In stock"),
    LIMITED("Limited stock"),
    PREORDER("Pre-order"),
    OUT_OF_STOCK("Out of stock"),
    UNKNOWN("Stock unknown");

    /** Can it be bought right now? Unknown counts, because most stores only list buyable items. */
    val buyable: Boolean get() = this == IN_STOCK || this == LIMITED || this == UNKNOWN
}

/** One offer for the item as a store shows it, in the store's own currency. */
@Serializable
data class Listing(
    val sourceId: String,
    val retailer: String,
    val title: String,
    val url: String,
    val price: Double,
    val currency: Currency,
    val shipsFrom: Country,
    /** Shipping in the listing's currency; null when the store didn't say (an estimate is used). */
    val shippingCost: Double? = null,
    val stockStatus: StockStatus = StockStatus.UNKNOWN,
    /** Units available, when the store publishes a count. */
    val stockCount: Int? = null,
    val stockNote: String? = null,
    val imageUrl: String? = null,
    /** The store charges duties/taxes at checkout and there's no broker fee on delivery. */
    val dutiesPrepaid: Boolean = false,
    /** shippingCost already includes the store's estimate of duties and import taxes (Amazon.com). */
    val importFeesIncluded: Boolean = false,
    /** When this offer was last seen; older ones are kept for a while if the store fails to answer. */
    val seenAt: Long = 0,
    /** Manufacturer model number, when the store publishes one; matched like the title. */
    val modelNumber: String? = null,
)

/** Everything you would pay, in CAD, to have the item delivered to you. */
@Serializable
data class CostBreakdown(
    val itemCad: Double,
    val shippingCad: Double,
    val shippingEstimated: Boolean,
    val fxFeeCad: Double,
    val dutyCad: Double,
    val taxCad: Double,
    val brokerageCad: Double,
    val totalCad: Double,
    val notes: List<String> = emptyList(),
)

@Serializable
data class PricedListing(val listing: Listing, val cost: CostBreakdown) {
    val totalCad: Double get() = cost.totalCad
}

@Serializable
enum class Province(val label: String, val gst: Double, val hst: Double, val pst: Double) {
    AB("Alberta", 0.05, 0.0, 0.0),
    BC("British Columbia", 0.05, 0.0, 0.07),
    MB("Manitoba", 0.05, 0.0, 0.07),
    NB("New Brunswick", 0.0, 0.15, 0.0),
    NL("Newfoundland and Labrador", 0.0, 0.15, 0.0),
    NS("Nova Scotia", 0.0, 0.14, 0.0),
    NT("Northwest Territories", 0.05, 0.0, 0.0),
    NU("Nunavut", 0.05, 0.0, 0.0),
    ON("Ontario", 0.0, 0.13, 0.0),
    PE("Prince Edward Island", 0.0, 0.15, 0.0),
    QC("Quebec", 0.05, 0.0, 0.09975),
    SK("Saskatchewan", 0.05, 0.0, 0.06),
    YT("Yukon", 0.05, 0.0, 0.0);

    /** GST or HST: the part the border collects on imports. */
    val federalPart: Double get() = if (hst > 0) hst else gst
    val totalRate: Double get() = federalPart + pst
}

/** Canadian customs duty for goods that don't qualify as made in the US/Mexico. Estimates; editable per item. */
@Serializable
enum class DutyCategory(val label: String, val defaultRatePct: Double) {
    ELECTRONICS("Computer parts & electronics", 0.0),
    APPLIANCES("Small appliances (estimate)", 6.0),
    TOOLS("Tools & hardware (estimate)", 5.0),
    SPORTS("Sports & outdoor (estimate)", 7.0),
    CLOTHING("Clothing", 18.0),
    FOOTWEAR("Footwear", 18.0),
    OTHER("Other (estimate)", 6.5),
}

@Serializable
data class PricePoint(
    val time: Long,
    /** Best all-in CAD price that could be bought at that time, null when nothing was in stock. */
    val bestCad: Double?,
    val retailer: String? = null,
    /** Cheapest all-in price ignoring stock. */
    val lowestAnyCad: Double? = null,
    /** Cheapest buyable all-in price at each store at that time. */
    val stores: Map<String, Double> = emptyMap(),
)

/** A RedFlagDeals Hot Deals thread that mentions the item. */
@Serializable
data class DealPost(
    val title: String,
    val url: String,
    val published: Long,
    val imageUrl: String? = null,
    /** Price mentioned in the title, if any (as posted, usually CAD before tax). */
    val price: Double? = null,
)

@Serializable
data class SourceError(val sourceId: String, val source: String, val message: String)

@Serializable
data class TrackedItem(
    val id: String,
    /** What to search for, e.g. "Intel Core i5-14600K". */
    val query: String,
    /** Words every result title must contain; empty = the words of the query. */
    val matchWords: List<String> = emptyList(),
    /** A result is dropped if its title contains any of these. */
    val excludeWords: List<String> = DEFAULT_EXCLUDES,
    val targetPriceCad: Double? = null,
    val minPriceCad: Double? = null,
    val dutyCategory: DutyCategory = DutyCategory.ELECTRONICS,
    /** Overrides the category's duty rate when set. */
    val dutyRatePct: Double? = null,
    /** Made in the US/Mexico (CUSMA): no duty from US sellers. */
    val cusmaOrigin: Boolean = false,
    val includeUsSellers: Boolean = true,
    /** Drop results far cheaper than the rest (usually accessories or the wrong product). */
    val ignoreOutliers: Boolean = true,
    /** Product pages to watch directly, from any store. */
    val watchUrls: List<String> = emptyList(),
    /** Listings the user marked "not this product". */
    val hiddenUrls: List<String> = emptyList(),
    val paused: Boolean = false,
    val createdAt: Long = 0,
    val lastChecked: Long? = null,
    val listings: List<PricedListing> = emptyList(),
    val errors: List<SourceError> = emptyList(),
    val history: List<PricePoint> = emptyList(),
    /** RedFlagDeals threads about this item, newest first. */
    val deals: List<DealPost> = emptyList(),
) {
    /** A product photo from any listing, for display. */
    val imageUrl: String? get() = listings.firstNotNullOfOrNull { it.listing.imageUrl }

    val effectiveDutyPct: Double get() = dutyRatePct ?: dutyCategory.defaultRatePct

    /** Best deal you can buy now (listings are kept sorted by all-in price). */
    val bestInStock: PricedListing? get() = listings.firstOrNull { it.listing.stockStatus.buyable }
    val cheapestAny: PricedListing? get() = listings.firstOrNull()

    companion object {
        val DEFAULT_EXCLUDES = listOf(
            "refurbished", "renewed", "used", "open box", "for parts", "pre-owned",
            "case for", "cover for", "replacement", "compatible with",
        )
    }
}

@Serializable
data class UserSettings(
    val province: Province = Province.ON,
    /** First 3 characters are enough; used for Best Buy stock levels near you. */
    val postalCode: String = "",
    val checkIntervalHours: Int = 6,
    /** Only alert when the best price falls by at least this many dollars ... */
    val minDropCad: Double = 1.0,
    /** ... and at least this percentage. */
    val minDropPct: Double = 0.0,
    val notifyBackInStock: Boolean = true,
    /** Bank / credit card fee on USD purchases. */
    val cardFxFeePct: Double = 2.5,
    /** Customs broker fee couriers charge on imports when the store doesn't prepay duties. */
    val courierBrokerageCad: Double = 20.0,
    /** Shipping to Canada when a US store doesn't say, in USD. */
    val usShippingEstimateUsd: Double = 25.0,
    /** Shipping when a Canadian store doesn't say, in CAD. */
    val caShippingEstimateCad: Double = 12.0,
    /** Add provincial sales tax on imports (QC/BC/MB/SK expect you to self-assess it). */
    val pstOnImports: Boolean = true,
    /** Manual USD→CAD rate; null = live Bank of Canada rate. */
    val usdCadOverride: Double? = null,
    /** Sources switched off by the user. */
    val disabledSources: Set<String> = emptySet(),
    /** SerpApi key for Google Shopping results (optional, free tier available). */
    val serpApiKey: String = "",
    /** Serper.dev key for Google Shopping results (optional, 2,500 free searches). */
    val serperKey: String = "",
    /** eBay developer app keys (optional, free) for new, fixed-price eBay listings. */
    val ebayClientId: String = "",
    val ebayClientSecret: String = "",
    /** Extra Shopify-based stores to search, by domain (e.g. "www.example.ca"). */
    val extraShopifyStores: List<String> = emptyList(),
    /** Watch RedFlagDeals Hot Deals for posts about tracked items. */
    val rfdAlerts: Boolean = true,
)

@Serializable
data class FxRate(val usdCad: Double, val asOf: String, val fetchedAt: Long, val source: String)
