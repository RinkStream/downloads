# PriceHawk (Android)

Tracks the products you want, such as **Ninja ES601C** or **Intel Core i5-14600K**, across Canadian and
US stores. It shows the **cheapest price delivered to you, in CAD, all-in**, and sends a notification
when that price drops, reaches your target, or the item comes back in stock.

**[⬇️ Download PriceHawk.apk](https://github.com/RinkStream/downloads/releases/download/pricehawk/PriceHawk.apk)**.
Open the link on your phone and tap the file. If Android asks, allow your browser to install apps.

## What "all-in CAD" includes

| Store in Canada | Store in the US |
|---|---|
| Price | Price converted at the Bank of Canada rate |
| Shipping (listed, or the store's usual rate) | Your card's foreign exchange fee (default 2.5%) |
| GST/HST + PST/QST for your province | Shipping to Canada |
| | Duty, based on the product type. There's none for computer parts or for goods made in the US/Mexico (CUSMA) |
| | GST/HST (+ PST, optional) on imports. None under CAD 40 |
| | Courier brokerage fee when something is owed at the border and the store didn't prepay it |

Tap any offer to see its breakdown. Duty, brokerage and unlisted shipping costs are **estimates**,
and you can change the defaults in Settings.

## Stores

* **Best Buy Canada**: price plus units left online and in nearby stores (set your postal code)
* **Newegg.ca / Newegg.com**: price, shipping and "only N left" counts
* **Amazon.ca / Amazon.com**: Amazon sometimes blocks automated checks. When it does, the item page says so
* **Memory Express**
* **Canada Computers**: its search loads with JavaScript, so add its product pages as links (below)
* **Google Shopping (Canada & US)** via a free [SerpApi](https://serpapi.com) key. This adds Walmart,
  Costco, Staples, The Source, Visions, London Drugs and many more stores
* **Any product page**: paste a link, or use *Share → PriceHawk* in your browser. This works on most
  stores that publish standard product data

## Tips

* Include the model number in the product name. Model numbers must match exactly, so `14600K`
  won't match `14600KF`, and `ES601C` won't match the US-only `ES601`. Brand words are optional,
  because stores often leave them out. For Best Buy, PriceHawk also checks the listed model number,
  since its titles often omit it.
* Tap ⋮ → *Not this product* on an offer to hide a wrong match.
* By default, results far cheaper than the rest are dropped, because they're usually accessories.
* Checks run in the background every 6 hours by default (Settings → Check every).

## Building

`PriceHawk/core` is the pricing engine, in plain Kotlin. Its tests run without the Android SDK:

    ./gradlew -p core test
    ./gradlew -p core run --args="Intel Core i5-14600K"   # live check of every store

The app: `./gradlew :app:assembleRelease` (needs the Android SDK). GitHub Actions builds it on every
push and publishes the download when `main` changes.
