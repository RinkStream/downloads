package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.PricedListing
import com.rinkstream.pricehawk.core.model.TrackedItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onEdit: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val item = state.items.firstOrNull { it.id == id }
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item?.query ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (id in checking) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { vm.checkNow(id) }) { Icon(Icons.Filled.Refresh, "Check now") }
                    }
                    IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (item?.paused == true) "Resume checking" else "Pause checking") },
                            onClick = { vm.togglePause(id); menu = false },
                        )
                        if (item?.hiddenUrls?.isNotEmpty() == true) {
                            DropdownMenuItem(
                                text = { Text("Show ${item.hiddenUrls.size} hidden listing(s) again") },
                                onClick = { vm.unhideAll(id); menu = false },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (item == null) return@Scaffold
        val best = item.bestInStock
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                if (best != null) BestCard(best, item, onOpen = { openUrl(context, best.listing.url) })
                else if (item.lastChecked == null || id in checking) Text("Searching stores…")
                else Text("Nothing in stock right now. You'll be notified when it is.", style = MaterialTheme.typography.bodyLarge)
            }
            if (item.history.count { it.bestCad != null } >= 2) {
                item { HistoryCard(item) }
            }
            item {
                Text(
                    "All offers (${item.listings.size}) · checked ${ago(item.lastChecked)}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(item.listings, key = { it.listing.url }) { pl ->
                ListingRow(
                    pl, isBest = pl === best,
                    onOpen = { openUrl(context, pl.listing.url) },
                    onHide = { vm.hideListing(id, pl.listing.url) },
                )
            }
            if (item.errors.isNotEmpty()) {
                item {
                    Column(Modifier.padding(top = 8.dp)) {
                        Text("Stores that didn't answer", style = MaterialTheme.typography.titleSmall)
                        item.errors.forEach {
                            Text(
                                "${it.source}: ${it.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    "Duties, taxes and fees are estimates for delivery to ${state.settings.province.label}. " +
                        "Tap an offer for its cost breakdown; use ⋮ to hide one that isn't this product.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BestCard(best: PricedListing, item: TrackedItem, onOpen: () -> Unit) {
    val l = best.listing
    val c = best.cost
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Best price delivered", style = MaterialTheme.typography.labelLarge)
            Text(money(c.totalCad), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("${l.retailer}${if (l.shipsFrom == Country.US) " · ships from the US" else ""}", style = MaterialTheme.typography.titleSmall)
            Text(l.title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            StockChip(l)
            item.targetPriceCad?.let { t ->
                val diff = c.totalCad - t
                Text(
                    if (diff <= 0) "At or below your target of ${money(t)}" else "${money(diff)} above your target of ${money(t)}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(6.dp))
            Breakdown(best)
        }
    }
}

@Composable
fun Breakdown(pl: PricedListing) {
    val c = pl.cost
    val l = pl.listing
    val itemLabel = if (l.currency.name == "USD") "Item (US$${"%.2f".format(l.price)})" else "Item"
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Line(itemLabel, c.itemCad)
        Line(if (c.shippingEstimated) "Shipping (estimated)" else "Shipping", c.shippingCad)
        if (c.fxFeeCad > 0) Line("Card exchange fee", c.fxFeeCad)
        if (c.dutyCad > 0) Line("Duty", c.dutyCad)
        Line(if (l.shipsFrom == Country.US) "Import taxes" else "Sales tax", c.taxCad)
        if (c.brokerageCad > 0) Line("Courier brokerage", c.brokerageCad)
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Line("Total (CAD)", c.totalCad, bold = true)
        c.notes.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Line(label: String, value: Double, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), fontWeight = if (bold) FontWeight.Bold else null)
        Text(money(value), fontWeight = if (bold) FontWeight.Bold else null)
    }
}

@Composable
private fun ListingRow(pl: PricedListing, isBest: Boolean, onOpen: () -> Unit, onHide: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val l = pl.listing
    OutlinedCard(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        l.retailer + if (isBest) "  ★ best" else "",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(l.title, style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) 4 else 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(money(pl.totalCad), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (l.currency.name == "USD") "US$${"%.2f".format(l.price)}" else "${money(l.price)} + tax",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Open in store") }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("Not this product — hide") }, onClick = { menu = false; onHide() })
                }
            }
            Spacer(Modifier.height(4.dp))
            StockChip(l)
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Column(Modifier.padding(end = 10.dp)) {
                    Breakdown(pl)
                    TextButton(onClick = onOpen) { Text("Open in store") }
                }
            }
        }
    }
}

@Composable
private fun HistoryCard(item: TrackedItem) {
    val points = item.history.filter { it.bestCad != null }
    val values = points.map { it.bestCad!! }
    val min = values.min()
    val max = values.max()
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Price history (best in stock)", style = MaterialTheme.typography.titleSmall)
            Row {
                Text("Low ${money(min)}", color = PriceColors.down, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text("High ${money(max)}", color = PriceColors.up, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val t0 = points.first().time.toFloat()
                val t1 = points.last().time.toFloat()
                val span = (t1 - t0).coerceAtLeast(1f)
                val range = (max - min).coerceAtLeast(1.0)
                fun x(t: Long) = (t - t0) / span * size.width
                fun y(v: Double) = (size.height - ((v - min) / range * size.height * 0.85 + size.height * 0.075)).toFloat()
                drawLine(gridColor, Offset(0f, y(min)), Offset(size.width, y(min)), strokeWidth = 1f)
                drawLine(gridColor, Offset(0f, y(max)), Offset(size.width, y(max)), strokeWidth = 1f)
                // Step line: a price holds until the next check changes it.
                val path = Path()
                points.forEachIndexed { i, p ->
                    val px = x(p.time)
                    val py = y(p.bestCad!!)
                    if (i == 0) path.moveTo(px, py) else {
                        path.lineTo(px, y(points[i - 1].bestCad!!))
                        path.lineTo(px, py)
                    }
                }
                drawPath(path, lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
                drawCircle(lineColor, 7f, Offset(x(points.last().time), y(values.last())))
            }
            Text(
                "Since ${ago(points.first().time)} · ${points.size} checks",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
