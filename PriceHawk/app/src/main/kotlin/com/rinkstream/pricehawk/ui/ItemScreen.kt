package com.rinkstream.pricehawk.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.History
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.PricedListing
import com.rinkstream.pricehawk.core.model.TrackedItem

@Composable
fun ItemScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onEdit: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val item = state.items.firstOrNull { it.id == id } ?: return
    val context = LocalContext.current
    val best = item.bestInStock
    val stats = History.stats(item)
    var showAllEvents by rememberSaveable { mutableStateOf(false) }
    val busy = id in checking

    Box(Modifier.fillMaxSize().background(P.c.paper)) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 48.dp),
    ) {
        item { TopBar(item, busy, onBack, onEdit, onRefresh = { vm.checkNow(id) }, onPause = { vm.togglePause(id) }, onUnhide = { vm.unhideAll(id) }) }

        // Hero
        item {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(item.query, style = MaterialTheme.typography.headlineLarge, color = P.c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Checked ${ago(item.lastChecked)}" + if (item.paused) " · paused" else "",
                            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    ProductImage(item.imageUrl, item.query, Modifier.size(92.dp), maxPx = 400, corner = 18.dp)
                }
                Spacer(Modifier.height(22.dp))
                if (best != null) {
                    Overline("Best price delivered")
                    Row(verticalAlignment = Alignment.Bottom) {
                        PriceText(best.totalCad, MaterialTheme.typography.displayLarge)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.padding(bottom = 8.dp)) {
                            when {
                                stats?.isAllTimeLow == true -> Tag("Lowest yet", fg = P.c.down, bg = P.c.downSoft)
                                priceChange(item)?.takeIf { it != 0.0 } != null -> DeltaPill(priceChange(item)!!)
                            }
                        }
                    }
                    Text(
                        "at ${best.listing.retailer}" + if (best.listing.shipsFrom == Country.US) ", shipped from the US" else "",
                        style = MaterialTheme.typography.bodyLarge, color = P.c.ink2,
                    )
                    Spacer(Modifier.height(6.dp))
                    StockDot(best.listing)
                    item.targetPriceCad?.let { t ->
                        Spacer(Modifier.height(10.dp))
                        val diff = best.totalCad - t
                        Text(
                            if (diff <= 0) "✓ Below your ${moneyShort(t)} target" else "${moneyShort(diff)} above your ${moneyShort(t)} target",
                            style = MaterialTheme.typography.bodyMedium, color = if (diff <= 0) P.c.down else P.c.muted,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("Open ${best.listing.retailer.substringBefore(" (").substringBefore(" ·")}", primary = true) {
                            openUrl(context, best.listing.url)
                        }
                    }
                } else {
                    Text(
                        when {
                            busy || item.lastChecked == null -> "Searching stores…"
                            item.listings.isNotEmpty() -> "Sold out everywhere right now. You'll get a notification when it's back."
                            else -> "No store has this yet. Try fewer words, or add a product link in Edit."
                        },
                        style = MaterialTheme.typography.bodyLarge, color = P.c.ink2,
                    )
                }
            }
        }

        // History
        if (item.history.isNotEmpty()) {
            item {
                Section("Price history")
                Panel(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                    Column(Modifier.padding(18.dp)) {
                        PriceChart(item)
                        if (stats != null) {
                            Spacer(Modifier.height(16.dp))
                            Hairline()
                            Spacer(Modifier.height(14.dp))
                            val varied = stats.high - stats.low >= 0.01
                            Row {
                                Stat("Low", stats.low, Modifier.weight(1f), if (varied) P.c.down else P.c.ink)
                                Stat("Average", stats.average, Modifier.weight(1f))
                                Stat("High", stats.high, Modifier.weight(1f), if (varied) P.c.up else P.c.ink)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (!varied) "No change since PriceHawk started watching ${ago(item.history.first().time).lowercase()}."
                                else "Lowest seen ${ago(stats.lowTime).lowercase()}" +
                                    (stats.lowest30d?.let { " · lowest in 30 days ${moneyShort(it)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                            )
                        }
                    }
                }
            }
        }

        // Offers
        item {
            Section("Where to buy", trailing = if (item.listings.isNotEmpty()) "${item.listings.size} offers" else null)
        }
        items(item.listings, key = { it.listing.url }) { pl ->
            OfferRow(pl, isBest = pl === best, onOpen = { openUrl(context, pl.listing.url) }, onHide = { vm.hideListing(id, pl.listing.url) })
        }
        if (item.listings.isNotEmpty()) item { Box(Modifier.padding(horizontal = 24.dp)) { Hairline() } }

        // Deals
        if (item.deals.isNotEmpty()) {
            item { Section("On RedFlagDeals") }
            items(item.deals, key = { "deal" + it.url }) { d ->
                Row(
                    Modifier.fillMaxWidth().clickable { openUrl(context, d.url) }.padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(d.title, style = MaterialTheme.typography.bodyLarge, color = P.c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Posted ${ago(d.published).lowercase()}", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                    }
                    d.price?.let { Spacer(Modifier.width(12.dp)); PriceText(it, MaterialTheme.typography.titleMedium, color = P.c.ink2) }
                }
            }
        }

        // Price log
        val events = History.events(item)
        if (events.size > 1) {
            item { Section("Price log") }
            items(if (showAllEvents) events else events.take(5), key = { "ev" + it.time }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shortDate(context, e.time), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR),
                        color = P.c.muted, modifier = Modifier.width(64.dp))
                    Text(
                        when {
                            e.to == null -> "Sold out"
                            e.from == null -> "First seen at ${e.retailer ?: "a store"}"
                            else -> e.retailer ?: ""
                        },
                        style = MaterialTheme.typography.bodyMedium, color = P.c.ink2, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (e.from != null && e.to != null) {
                        DeltaPill(e.to!! - e.from!!)
                        Spacer(Modifier.width(10.dp))
                    }
                    e.to?.let { PriceText(it, MaterialTheme.typography.bodyLarge) }
                }
            }
            if (events.size > 5) {
                item {
                    Text(
                        if (showAllEvents) "Show less" else "Show all ${events.size} changes",
                        style = MaterialTheme.typography.labelLarge, color = P.c.accent,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).clickable { showAllEvents = !showAllEvents },
                    )
                }
            }
        }

        // Stores that failed
        if (item.errors.isNotEmpty()) {
            item {
                Section("Didn't answer this time")
                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.errors.forEach { e ->
                        Text("${e.source} — ${e.message}", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                    }
                }
            }
        }

        item {
            Text(
                "Totals include shipping, taxes for ${state.settings.province.label}, and for US stores the exchange rate, " +
                    "your card's FX fee, duty and brokerage. Duty and brokerage are estimates.",
                style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp),
            )
        }
    }
    StatusBarScrim(Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun TopBar(
    item: TrackedItem, busy: Boolean, onBack: () -> Unit, onEdit: () -> Unit,
    onRefresh: () -> Unit, onPause: () -> Unit, onUnhide: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = P.c.ink) }
        Spacer(Modifier.weight(1f))
        if (busy) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 1.5.dp, color = P.c.muted)
            }
        } else {
            IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, "Check now", tint = P.c.ink2) }
        }
        IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Edit", tint = P.c.ink2) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More", tint = P.c.ink2) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (item.paused) "Resume checking" else "Pause checking") }, onClick = { menu = false; onPause() })
                if (item.hiddenUrls.isNotEmpty()) {
                    DropdownMenuItem(text = { Text("Show ${item.hiddenUrls.size} hidden offer(s)") }, onClick = { menu = false; onUnhide() })
                }
            }
        }
    }
}

@Composable
fun Section(title: String, trailing: String? = null) {
    Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = P.c.ink, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall, color = P.c.muted)
    }
}

@Composable
private fun Stat(label: String, value: Double, modifier: Modifier, color: androidx.compose.ui.graphics.Color = P.c.ink) {
    Column(modifier) {
        Overline(label)
        Spacer(Modifier.height(2.dp))
        PriceText(value, MaterialTheme.typography.titleMedium, color = color)
    }
}

@Composable
fun PillButton(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = if (primary) P.c.ink else P.c.card
    val fg = if (primary) P.c.paper else P.c.ink
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = if (enabled) fg else P.c.muted,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (enabled) bg else P.c.hairline)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
    )
}

@Composable
private fun OfferRow(pl: PricedListing, isBest: Boolean, onOpen: () -> Unit, onHide: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val l = pl.listing
    Column(Modifier.padding(horizontal = 24.dp)) {
        Hairline()
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StoreMark(l.retailer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        l.retailer, style = MaterialTheme.typography.titleSmall, color = P.c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isBest) { Spacer(Modifier.width(6.dp)); Tag("Best") }
                }
                Spacer(Modifier.height(3.dp))
                StockDot(l)
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                PriceText(pl.totalCad, MaterialTheme.typography.titleLarge, color = if (l.stockStatus.buyable) P.c.ink else P.c.muted)
                Text(
                    if (l.currency.name == "USD") "US$${"%.2f".format(l.price)} + import" else "${moneyShort(l.price)} + tax",
                    style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                )
            }
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 48.dp, bottom = 16.dp)) {
                Text(l.title, style = MaterialTheme.typography.bodySmall, color = P.c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                Receipt(pl)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton("Open store", primary = true, onClick = onOpen)
                    Box {
                        PillButton("Not this product") { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Hide this offer") }, onClick = { menu = false; onHide() })
                        }
                    }
                }
            }
        }
    }
}
