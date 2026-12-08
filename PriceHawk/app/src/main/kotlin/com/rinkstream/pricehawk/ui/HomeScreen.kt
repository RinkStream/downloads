package com.rinkstream.pricehawk.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.History
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.work.Notifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, onOpen: (String) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(Notifier.canNotify(context)) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
    var refreshing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<TrackedItem?>(null) }

    LaunchedEffect(Unit) {
        if (!canNotify && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(checking.isEmpty()) { if (checking.isEmpty()) refreshing = false }

    Box(Modifier.fillMaxSize().background(P.c.paper)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; vm.checkAll() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp),
            ) {
                item { Header(state.items, checking.isNotEmpty(), onSettings, state.settings.province.label) }
                if (!canNotify) {
                    item {
                        Notice(
                            "Notifications are off, so PriceHawk can't tell you when prices drop.",
                            if (Build.VERSION.SDK_INT >= 33) "Turn on" else null,
                        ) { askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                }
                if (state.items.isEmpty()) {
                    item { Empty(onAdd) }
                }
                items(state.items, key = { it.id }) { item ->
                    ItemRow(
                        item, item.id in checking,
                        onClick = { onOpen(item.id) },
                        onPause = { vm.togglePause(item.id) },
                        onDelete = { confirmDelete = item },
                    )
                }
            }
        }

        // Add button, bottom right, clear of the navigation bar.
        Row(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp)
                .clip(RoundedCornerShape(50)).background(P.c.ink).clickable(onClick = onAdd)
                .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, null, tint = P.c.paper, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Watch an item", style = MaterialTheme.typography.labelLarge, color = P.c.paper)
        }
        StatusBarScrim(Modifier.align(Alignment.TopCenter))
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Stop watching?") },
            text = { Text("${item.query} and its price history will be removed.") },
            confirmButton = { TextButton(onClick = { vm.delete(item.id); confirmDelete = null }) { Text("Remove", color = P.c.up) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
            containerColor = P.c.card,
        )
    }
}

@Composable
private fun Header(items: List<TrackedItem>, busy: Boolean, onSettings: () -> Unit, province: String) {
    val drops = items.count { (priceChange(it) ?: 0.0) < 0 }
    val lows = items.count { History.stats(it)?.isAllTimeLow == true }
    Column(Modifier.statusBarsPadding().padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline("PriceHawk", Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp, color = P.c.muted)
            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings", tint = P.c.ink2) }
        }
        Text("Watchlist", style = MaterialTheme.typography.displaySmall, color = P.c.ink)
        Spacer(Modifier.height(6.dp))
        val summary = when {
            items.isEmpty() -> "Prices delivered to $province, all-in."
            drops + lows == 0 -> "${items.size} ${if (items.size == 1) "item" else "items"} · all-in prices delivered to $province"
            else -> listOfNotNull(
                if (drops > 0) "$drops cheaper since last change" else null,
                if (lows > 0) "$lows at an all-time low" else null,
            ).joinToString(" · ")
        }
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = P.c.muted)
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun Notice(text: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(P.c.upSoft).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = P.c.ink, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        if (action != null) TextButton(onClick = onAction) { Text(action, color = P.c.up) }
    }
}

@Composable
private fun Empty(onAdd: () -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 32.dp)) {
        Text(
            "What are you waiting\nto get cheaper?",
            style = MaterialTheme.typography.headlineMedium, color = P.c.ink,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Add a product, like a Ninja ES601C or an Intel 14600K. PriceHawk checks Canadian and US stores " +
                "and shows what it would really cost you, with shipping, duty and tax included.",
            style = MaterialTheme.typography.bodyLarge, color = P.c.ink2,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "Add your first item →", style = MaterialTheme.typography.labelLarge, color = P.c.accent,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAdd).padding(vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(item: TrackedItem, busy: Boolean, onClick: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val best = item.bestInStock
    val change = priceChange(item)
    val stats = History.stats(item)
    val spark = History.points(item).takeLast(30).map { it.bestCad!! }

    Box {
        Column(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 24.dp),
        ) {
            Hairline()
            Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                ProductImage(item.imageUrl, item.query, Modifier.size(56.dp), maxPx = 180)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.query, style = MaterialTheme.typography.titleMedium, color = if (item.paused) P.c.muted else P.c.ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    when {
                        busy && item.lastChecked == null -> Text("Searching stores…", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                        item.paused -> Text("Paused", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                        best != null -> Text(
                            best.listing.retailer.substringBefore(" ("), style = MaterialTheme.typography.bodySmall,
                            color = P.c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        item.listings.isNotEmpty() -> Text("Sold out everywhere", style = MaterialTheme.typography.bodySmall, color = P.c.up)
                        item.lastChecked != null -> Text("No matches yet", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                    }
                    if (best != null) {
                        Spacer(Modifier.height(4.dp))
                        StockDot(best.listing)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (best != null) {
                        PriceText(best.totalCad, MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(4.dp))
                        when {
                            stats?.isAllTimeLow == true -> Tag("Lowest yet", fg = P.c.down, bg = P.c.downSoft)
                            change != null && change != 0.0 -> DeltaPill(change)
                            item.targetPriceCad != null && best.totalCad <= item.targetPriceCad!! -> Tag("Target hit")
                        }
                    } else if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 1.5.dp, color = P.c.muted)
                    }
                    if (spark.size >= 3) {
                        Spacer(Modifier.height(8.dp))
                        Sparkline(spark, Modifier.width(64.dp).height(18.dp), color = P.c.muted)
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(if (item.paused) "Resume checking" else "Pause checking") }, onClick = { menu = false; onPause() })
            DropdownMenuItem(text = { Text("Stop watching", color = P.c.up) }, onClick = { menu = false; onDelete() })
        }
    }
}

/** Change of the best in-stock price since it was last different. */
fun priceChange(item: TrackedItem): Double? {
    val points = item.history.mapNotNull { it.bestCad }
    if (points.size < 2) return null
    val now = points.last()
    val previous = points.dropLast(1).lastOrNull { kotlin.math.abs(it - now) >= 0.005 } ?: return 0.0
    return now - previous
}
