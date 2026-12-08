package com.rinkstream.pricehawk.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.work.Notifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemsScreen(vm: AppViewModel, onOpen: (String) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(Notifier.canNotify(context)) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }

    LaunchedEffect(Unit) {
        if (!canNotify && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PriceHawk") },
                actions = {
                    if (checking.isNotEmpty()) {
                        CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { vm.checkAll() }, enabled = state.items.isNotEmpty()) {
                            Icon(Icons.Filled.Refresh, "Check all now")
                        }
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Track item") })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        if (state.items.isEmpty()) {
            EmptyState(Modifier.padding(pad))
            return@Scaffold
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!canNotify) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Notifications are off, so you won't hear about price drops.", Modifier.weight(1f))
                            if (Build.VERSION.SDK_INT >= 33) {
                                TextButton(onClick = { askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Turn on") }
                            }
                        }
                    }
                }
            }
            items(state.items, key = { it.id }) { item ->
                ItemCard(item, item.id in checking) { onOpen(item.id) }
            }
            item {
                Text(
                    "All prices are in CAD, delivered to ${state.settings.province.label}: shipping, duties, taxes and fees included.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Nothing tracked yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap \"Track item\" and type a product, like \"Ninja ES601C\" or \"Intel Core i5-14600K\". " +
                "PriceHawk searches Canadian and US stores and shows the cheapest price delivered to you, in CAD, " +
                "with shipping, duties and taxes included. You can also share a product page to PriceHawk from your browser.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ItemCard(item: TrackedItem, busy: Boolean, onClick: () -> Unit) {
    val best = item.bestInStock
    val change = priceChange(item)
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.query, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else if (item.paused) Text("Paused", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(6.dp))
            when {
                best != null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(money(best.totalCad), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        if (change != null && change != 0.0) {
                            val down = change < 0
                            Icon(
                                if (down) Icons.AutoMirrored.Filled.TrendingDown else Icons.AutoMirrored.Filled.TrendingUp, null,
                                tint = if (down) PriceColors.down else PriceColors.up, modifier = Modifier.size(18.dp),
                            )
                            Text(
                                (if (down) "−" else "+") + money(kotlin.math.abs(change)),
                                color = if (down) PriceColors.down else PriceColors.up,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    Text(
                        "${best.listing.retailer} · all-in",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    StockChip(best.listing)
                }
                item.listings.isNotEmpty() -> Text("Out of stock everywhere (cheapest ${money(item.listings.first().totalCad)})")
                item.lastChecked == null -> Text("Checking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Text("No matching listings found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            val target = item.targetPriceCad?.let { " · target ${money(it)}" } ?: ""
            Text(
                "Checked ${ago(item.lastChecked)}$target",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Change of the best in-stock price since the previous check that had a different price. */
fun priceChange(item: TrackedItem): Double? {
    val points = item.history.mapNotNull { it.bestCad }
    if (points.size < 2) return null
    val now = points.last()
    val previous = points.dropLast(1).lastOrNull { it != now } ?: return 0.0
    return now - previous
}
