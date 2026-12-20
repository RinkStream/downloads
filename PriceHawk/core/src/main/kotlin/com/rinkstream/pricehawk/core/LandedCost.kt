package com.rinkstream.pricehawk.core

import com.rinkstream.pricehawk.core.model.CostBreakdown
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Currency
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.PricedListing
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import kotlin.math.roundToLong

/** What a store typically charges to ship, when a listing doesn't say. */
data class ShippingProfile(
    /** Cost in the store's currency; null = use the user's default estimate. */
    val flatCost: Double? = null,
    /** Free shipping at or above this order value, in the store's currency. */
    val freeOver: Double? = null,
    val dutiesPrepaid: Boolean = false,
)

object ShippingProfiles {
    private val byRetailer = mapOf(
        "best buy" to ShippingProfile(flatCost = 7.99, freeOver = 35.0),
        "amazon.ca" to ShippingProfile(flatCost = 6.99, freeOver = 35.0),
        "amazon.com" to ShippingProfile(flatCost = 20.0, dutiesPrepaid = true),
        "newegg.ca" to ShippingProfile(flatCost = 9.99, freeOver = 99.0),
        "canada computers" to ShippingProfile(flatCost = 14.99, freeOver = 199.0),
        "memory express" to ShippingProfile(flatCost = 14.99),
        "walmart" to ShippingProfile(flatCost = 5.99, freeOver = 35.0),
        "costco" to ShippingProfile(flatCost = 0.0),
        "staples" to ShippingProfile(flatCost = 9.99, freeOver = 45.0),
        "the source" to ShippingProfile(flatCost = 9.99, freeOver = 49.0),
        "visions" to ShippingProfile(flatCost = 14.99),
        "b&h" to ShippingProfile(flatCost = 25.0, dutiesPrepaid = true),
        "bhphotovideo" to ShippingProfile(flatCost = 25.0, dutiesPrepaid = true),
    )

    fun forRetailer(retailer: String): ShippingProfile {
        val r = retailer.lowercase()
        return byRetailer.entries.firstOrNull { r.contains(it.key) }?.value ?: ShippingProfile()
    }
}

/**
 * Works out the all-in CAD price of a listing delivered to the user's province.
 *
 * Canadian store: price + shipping + GST/HST/PST.
 * US store: price and shipping converted at the bank rate plus the card's FX fee, then
 *  - duty on the goods unless they're made in the US/Mexico (CUSMA) or the value is CAD 20 or less,
 *  - GST/HST (+ PST, by setting) on goods + shipping + duty unless the value is CAD 40 or less
 *    (the CUSMA courier tax exemption),
 *  - a courier brokerage fee when anything is owed at the border and the store didn't prepay it.
 * These are estimates: real duty depends on the exact tariff code.
 */
class LandedCostCalculator(private val settings: UserSettings, private val usdCad: Double) {

    fun price(listing: Listing, item: TrackedItem): PricedListing = PricedListing(listing, breakdown(listing, item))

    fun breakdown(listing: Listing, item: TrackedItem): CostBreakdown {
        val notes = mutableListOf<String>()
        val bankRate = if (listing.currency == Currency.USD) usdCad else 1.0
        val profile = ShippingProfiles.forRetailer(listing.retailer)

        // Shipping, in the listing's currency.
        var shippingEstimated = false
        val shipping = listing.shippingCost ?: run {
            shippingEstimated = true
            when {
                profile.freeOver != null && listing.price >= profile.freeOver -> 0.0
                profile.flatCost != null -> profile.flatCost
                listing.shipsFrom == Country.US && listing.currency == Currency.USD -> settings.usShippingEstimateUsd
                listing.shipsFrom == Country.US -> settings.usShippingEstimateUsd * usdCad
                else -> settings.caShippingEstimateCad
            }
        }
        if (shippingEstimated) notes += "Shipping is an estimate (the store didn't list it)."

        val itemCad = listing.price * bankRate
        val shippingCad = shipping * bankRate
        val fxFee = if (listing.currency == Currency.USD) (itemCad + shippingCad) * settings.cardFxFeePct / 100 else 0.0
        if (listing.currency == Currency.USD) {
            notes += "USD converted at %.4f + %.1f%% card fee.".format(usdCad, settings.cardFxFeePct)
        }

        val province = settings.province
        var duty = 0.0
        var tax: Double
        var brokerage = 0.0

        if (listing.shipsFrom == Country.CA) {
            tax = (itemCad + shippingCad) * province.totalRate
        } else if (listing.importFeesIncluded) {
            tax = 0.0
            notes += "Shipping includes the store's import charges (duties and taxes)."
        } else {
            val valueForDuty = itemCad + fxFee * (itemCad / (itemCad + shippingCad).coerceAtLeast(0.01))
            val dutyPct = item.effectiveDutyPct
            duty = when {
                item.cusmaOrigin -> 0.0.also { notes += "No duty: made in the US/Mexico (CUSMA)." }
                valueForDuty <= DUTY_FREE_LIMIT_CAD -> 0.0
                else -> valueForDuty * dutyPct / 100
            }
            if (duty > 0) notes += "Duty %.1f%% (%s).".format(dutyPct, item.dutyCategory.label)
            val taxable = valueForDuty + shippingCad + duty
            tax = if (valueForDuty <= TAX_FREE_LIMIT_CAD) {
                notes += "Under CAD 40: no import taxes (CUSMA courier limit)."
                0.0
            } else {
                taxable * province.federalPart + if (settings.pstOnImports) taxable * province.pst else 0.0
            }
            val owesAtBorder = duty + tax > 0
            val prepaid = listing.dutiesPrepaid || profile.dutiesPrepaid
            if (owesAtBorder && !prepaid) {
                brokerage = settings.courierBrokerageCad
                notes += "Includes a courier brokerage fee estimate."
            } else if (prepaid) {
                notes += "Store collects duties/taxes at checkout (no broker fee)."
            }
        }

        val total = itemCad + shippingCad + fxFee + duty + tax + brokerage
        return CostBreakdown(
            itemCad = itemCad.cents(),
            shippingCad = shippingCad.cents(),
            shippingEstimated = shippingEstimated,
            fxFeeCad = fxFee.cents(),
            dutyCad = duty.cents(),
            taxCad = tax.cents(),
            brokerageCad = brokerage.cents(),
            totalCad = total.cents(),
            notes = notes,
        )
    }

    companion object {
        /** Non-CUSMA goods valued at CAD 20 or less enter duty-free. */
        const val DUTY_FREE_LIMIT_CAD = 20.0
        /** Courier shipments from the US valued at CAD 40 or less enter tax-free. */
        const val TAX_FREE_LIMIT_CAD = 40.0
    }
}

internal fun Double.cents(): Double = (this * 100).roundToLong() / 100.0
