package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rinkstream.pricehawk.core.model.DutyCategory
import com.rinkstream.pricehawk.core.model.TrackedItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditItemScreen(
    vm: AppViewModel,
    id: String?,
    sharedUrl: String?,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
    onDeleted: () -> Unit,
) {
    val existing = id?.let { vm.repo.item(it) }
    val start = existing ?: TrackedItem(id = "", query = "", watchUrls = listOfNotNull(sharedUrl))

    var query by rememberSaveable { mutableStateOf(start.query) }
    var matchWords by rememberSaveable { mutableStateOf(start.matchWords.joinToString(", ")) }
    var excludeWords by rememberSaveable { mutableStateOf(start.excludeWords.joinToString(", ")) }
    var target by rememberSaveable { mutableStateOf(start.targetPriceCad?.let { "%.2f".format(it) } ?: "") }
    var minPrice by rememberSaveable { mutableStateOf(start.minPriceCad?.let { "%.0f".format(it) } ?: "") }
    var category by rememberSaveable { mutableStateOf(start.dutyCategory) }
    var dutyPct by rememberSaveable { mutableStateOf(start.dutyRatePct?.toString() ?: "") }
    var cusma by rememberSaveable { mutableStateOf(start.cusmaOrigin) }
    var includeUs by rememberSaveable { mutableStateOf(start.includeUsSellers) }
    var outliers by rememberSaveable { mutableStateOf(start.ignoreOutliers) }
    var urls by rememberSaveable { mutableStateOf(start.watchUrls.joinToString("\n")) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    fun words(s: String) = s.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    val urlList = urls.split('\n', ' ').map { it.trim() }.filter { it.startsWith("http") }
    val canSave = query.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Track an item" else "Edit item") },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, "Cancel") } },
                actions = {
                    TextButton(enabled = canSave, onClick = {
                        val item = start.copy(
                            query = query.trim(),
                            matchWords = words(matchWords),
                            excludeWords = words(excludeWords),
                            targetPriceCad = target.replace(",", "").replace("$", "").toDoubleOrNull(),
                            minPriceCad = minPrice.replace(",", "").replace("$", "").toDoubleOrNull(),
                            dutyCategory = category,
                            dutyRatePct = dutyPct.toDoubleOrNull(),
                            cusmaOrigin = cusma,
                            includeUsSellers = includeUs,
                            ignoreOutliers = outliers,
                            watchUrls = urlList,
                            // Changing what to look for makes the old offers meaningless.
                            listings = if (existing != null && existing.query != query.trim()) emptyList() else start.listings,
                        )
                        vm.save(item, onDone)
                    }) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                query, { query = it }, label = { Text("Product") },
                placeholder = { Text("e.g. Ninja ES601C or Intel Core i5-14600K") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Hint("Include the model number. Results must contain every word you type (so 14600K won't match 14600KF).")

            OutlinedTextField(
                target, { target = it }, label = { Text("Alert me at or below (CAD, all-in) — optional") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Hint("You're always notified when the best price drops. A target adds an alert when the price reaches it.")

            Picker(
                "Product type (for import duty)", category, DutyCategory.entries.toList(),
                { "${it.label} — ${"%.1f".format(it.defaultRatePct)}%" }, { category = it },
                Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                dutyPct, { dutyPct = it }, label = { Text("Custom duty % (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            ToggleRow("Include US stores", "Converted to CAD with shipping, duty, taxes and broker fees.", includeUs) { includeUs = it }
            ToggleRow("Made in the US or Mexico", "No duty from US stores under CUSMA.", cusma) { cusma = it }

            Text("Matching", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(
                matchWords, { matchWords = it }, label = { Text("Required words (optional)") },
                placeholder = { Text("Defaults to the words of the product name") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                excludeWords, { excludeWords = it }, label = { Text("Ignore titles containing") },
                modifier = Modifier.fillMaxWidth(),
            )
            Hint("Comma-separated, e.g. refurbished, open box, bundle.")
            OutlinedTextField(
                minPrice, { minPrice = it }, label = { Text("Ignore items cheaper than (CAD) — optional") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            ToggleRow("Ignore suspiciously cheap results", "Drops results far below the others (usually accessories).", outliers) { outliers = it }

            Text("Product pages to watch", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(
                urls, { urls = it }, label = { Text("Links, one per line (optional)") },
                minLines = 2, modifier = Modifier.fillMaxWidth(),
            )
            Hint("Any store works (Walmart, Costco, Staples, B&H…). Tip: in your browser, Share → PriceHawk adds the page here.")

            if (existing != null) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(top = 16.dp)) {
                    Text("Stop tracking this item", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Stop tracking?") },
            text = { Text("\"${existing.query}\" and its price history will be deleted.") },
            confirmButton = {
                TextButton(onClick = { vm.delete(existing.id); confirmDelete = false; onDeleted() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun Hint(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 0.dp),
    )
}

@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Hint(subtitle)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
