package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rinkstream.pricehawk.core.model.DutyCategory
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.Suggestion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddScreen(vm: AppViewModel, sharedUrl: String?, onClose: () -> Unit, onSaved: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var includeUs by rememberSaveable { mutableStateOf(true) }
    var category by rememberSaveable { mutableStateOf(DutyCategory.ELECTRONICS) }
    var target by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TrackedItem?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var unchecked by remember { mutableStateOf(setOf<String>()) }
    var suggestions by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    var suggesting by remember { mutableStateOf(false) }
    // The text that was last searched or picked; suggestions stay away until it changes.
    var settled by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    fun draft() = TrackedItem(
        id = "", query = query.trim(), includeUsSellers = includeUs, dutyCategory = category,
        watchUrls = listOfNotNull(sharedUrl),
        targetPriceCad = target.replace("$", "").replace(",", "").toDoubleOrNull(),
    )

    fun search() {
        if (query.isBlank()) return
        keyboard?.hide()
        settled = query
        suggestions = emptyList()
        searching = true
        error = null
        unchecked = emptySet()
        scope.launch {
            runCatching { vm.repo.preview(draft()) }
                .onSuccess { result = it }
                .onFailure { error = it.message ?: "Search failed" }
            searching = false
        }
    }

    LaunchedEffect(Unit) { focus.requestFocus() }

    // Search as you type: wait for a pause, then ask the fast stores.
    LaunchedEffect(query) {
        val text = query.trim()
        if (text.length < 3 || query == settled) {
            suggestions = emptyList(); suggesting = false
            return@LaunchedEffect
        }
        delay(450)
        suggesting = true
        val found = runCatching { vm.repo.suggest(text) }.getOrDefault(emptyList())
        if (query.trim() == text && query != settled) suggestions = found
        suggesting = false
    }

    Box(Modifier.fillMaxSize().background(P.c.paper)) {
        LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 140.dp)) {
            item {
                Row(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close", tint = P.c.ink) }
                }
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text("What should\nPriceHawk watch?", style = MaterialTheme.typography.headlineLarge, color = P.c.ink)
                    Spacer(Modifier.height(20.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { if (it != query) { query = it; if (it != settled) result = null } },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleLarge.copy(color = P.c.ink),
                        cursorBrush = SolidColor(P.c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        decorationBox = { inner ->
                            Column {
                                Box(Modifier.padding(vertical = 10.dp)) {
                                    if (query.isEmpty()) Text("Ninja ES601C", style = MaterialTheme.typography.titleLarge, color = P.c.muted.copy(alpha = 0.6f))
                                    inner()
                                }
                                Box(Modifier.fillMaxWidth().height(2.dp).background(if (query.isEmpty()) P.c.hairline else P.c.ink)) {
                                    if (suggesting) androidx.compose.material3.LinearProgressIndicator(
                                        Modifier.fillMaxSize(), color = P.c.accent, trackColor = P.c.ink,
                                    )
                                }
                            }
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Use the model number. It has to match exactly, so 14600K won't pick up 14600KF.",
                        style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                    )
                    if (suggestions.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Overline("Pick a product")
                        Spacer(Modifier.height(4.dp))
                        suggestions.forEach { sg ->
                            SuggestionRow(sg) {
                                query = sg.query
                                search()
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Or keep typing and tap Search stores to look everywhere.",
                            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                        )
                    }
                    sharedUrl?.let {
                        Spacer(Modifier.height(12.dp))
                        Tag("Also watching the page you shared")
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Include US stores", style = MaterialTheme.typography.bodyLarge, color = P.c.ink)
                            Text("Converted to CAD with duty, tax and fees", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
                        }
                        Switch(
                            checked = includeUs, onCheckedChange = { includeUs = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = P.c.accent, checkedThumbColor = P.c.onAccent),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Overline("Kind of product (sets import duty)")
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            DutyCategory.ELECTRONICS to "Electronics",
                            DutyCategory.APPLIANCES to "Appliances",
                            DutyCategory.TOOLS to "Tools",
                            DutyCategory.SPORTS to "Sports",
                            DutyCategory.CLOTHING to "Clothing",
                            DutyCategory.OTHER to "Other",
                        ).forEach { (c, label) -> Chip(label, c == category) { category = c } }
                    }
                    Spacer(Modifier.height(22.dp))
                    PillButton(if (result == null) "Search stores" else "Search again", primary = result == null, enabled = query.isNotBlank() && !searching) { search() }
                }
            }

            if (searching) {
                item {
                    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 1.5.dp, color = P.c.accent)
                        Spacer(Modifier.width(12.dp))
                        Text("Checking stores in Canada${if (includeUs) " and the US" else ""}…", color = P.c.ink2)
                    }
                }
            }
            error?.let { e -> item { Text(e, color = P.c.up, modifier = Modifier.padding(24.dp)) } }

            val r = result
            if (r != null && !searching) {
                item {
                    Section("Found ${r.listings.size} ${if (r.listings.size == 1) "offer" else "offers"}", trailing = if (r.listings.isNotEmpty()) "Untick wrong ones" else null)
                    if (r.listings.isEmpty()) {
                        Text(
                            "Nothing matched. Try fewer words, check the model number, or add more stores in Settings → Sources.",
                            style = MaterialTheme.typography.bodyMedium, color = P.c.ink2, modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
                items(r.listings, key = { it.listing.url }) { pl ->
                    val on = pl.listing.url !in unchecked
                    Row(
                        Modifier.fillMaxWidth().clickable { unchecked = if (on) unchecked + pl.listing.url else unchecked - pl.listing.url }
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape)
                                .background(if (on) P.c.ink else P.c.paper)
                                .border(1.5.dp, if (on) P.c.ink else P.c.hairline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(Icons.Rounded.Check, null, tint = P.c.paper, modifier = Modifier.size(14.dp)) }
                        Spacer(Modifier.width(12.dp))
                        ProductImage(pl.listing.imageUrl, pl.listing.retailer, Modifier.size(44.dp), maxPx = 150, corner = 10.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.listing.retailer, style = MaterialTheme.typography.titleSmall, color = if (on) P.c.ink else P.c.muted, maxLines = 1)
                            Text(pl.listing.title, style = MaterialTheme.typography.bodySmall, color = P.c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        PriceText(pl.totalCad, MaterialTheme.typography.titleMedium, color = if (on) P.c.ink else P.c.muted)
                    }
                }
                val best = r.listings.firstOrNull { it.listing.url !in unchecked && it.listing.stockStatus.buyable }
                item {
                    Section("Alert me below")
                    Column(Modifier.padding(horizontal = 24.dp)) {
                        Text(
                            "You'll hear about every price drop. A target adds an alert when it gets there.",
                            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
                        )
                        Spacer(Modifier.height(12.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("No target", target.isBlank()) { target = "" }
                            if (best != null) {
                                listOf(5, 10, 15, 20).forEach { pct ->
                                    val v = Math.floor(best.totalCad * (1 - pct / 100.0))
                                    val s = "%.0f".format(v)
                                    Chip("${moneyShort(v)} (−$pct%)", target == s) { target = s }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        BasicTextField(
                            value = target, onValueChange = { target = it.filter { c -> c.isDigit() || c == '.' } },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(color = P.c.ink, fontFeatureSettings = TABULAR),
                            cursorBrush = SolidColor(P.c.accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            decorationBox = { inner ->
                                Row(
                                    Modifier.clip(RoundedCornerShape(12.dp)).background(P.c.card).padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("$ ", style = MaterialTheme.typography.titleMedium, color = P.c.muted)
                                    Box(Modifier.width(120.dp)) {
                                        if (target.isEmpty()) Text("Custom target", style = MaterialTheme.typography.titleMedium, color = P.c.muted.copy(alpha = 0.6f))
                                        inner()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        StatusBarScrim(Modifier.align(Alignment.TopCenter))
        // Watch button pinned to the bottom once there's something to watch.
        val r = result
        if (r != null && !searching && query.isNotBlank()) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                FadeBottom(Modifier.fillMaxWidth().height(24.dp))
                Box(Modifier.fillMaxWidth().background(P.c.paper).navigationBarsPadding().imePadding().padding(16.dp)) {
                    Text(
                        "Watch ${query.trim()}",
                        style = MaterialTheme.typography.labelLarge, color = P.c.paper,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(P.c.ink)
                            .clickable {
                                val item = draft().copy(
                                    hiddenUrls = unchecked.toList(),
                                    listings = r.listings.filter { it.listing.url !in unchecked },
                                    errors = r.errors,
                                )
                                vm.save(item, onSaved)
                            }
                            .padding(vertical = 16.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) P.c.paper else P.c.ink2,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) P.c.ink else P.c.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
private fun SuggestionRow(s: Suggestion, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onPick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProductImage(s.imageUrl, s.store, Modifier.size(48.dp), maxPx = 160, corner = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title, style = MaterialTheme.typography.bodyMedium, color = P.c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(s.model, s.store).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = P.c.muted, maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text("Pick", style = MaterialTheme.typography.labelLarge, color = P.c.accent)
    }
}
