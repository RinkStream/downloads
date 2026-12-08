package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditItemScreen(vm: AppViewModel, id: String, onDone: () -> Unit, onDeleted: () -> Unit) {
    val existing = vm.repo.item(id) ?: return
    var query by rememberSaveable { mutableStateOf(existing.query) }
    var matchWords by rememberSaveable { mutableStateOf(existing.matchWords.joinToString(", ")) }
    var excludeWords by rememberSaveable { mutableStateOf(existing.excludeWords.joinToString(", ")) }
    var target by rememberSaveable { mutableStateOf(existing.targetPriceCad?.let { "%.2f".format(it) } ?: "") }
    var minPrice by rememberSaveable { mutableStateOf(existing.minPriceCad?.let { "%.0f".format(it) } ?: "") }
    var category by rememberSaveable { mutableStateOf(existing.dutyCategory) }
    var dutyPct by rememberSaveable { mutableStateOf(existing.dutyRatePct?.toString() ?: "") }
    var cusma by rememberSaveable { mutableStateOf(existing.cusmaOrigin) }
    var includeUs by rememberSaveable { mutableStateOf(existing.includeUsSellers) }
    var outliers by rememberSaveable { mutableStateOf(existing.ignoreOutliers) }
    var urls by rememberSaveable { mutableStateOf(existing.watchUrls.joinToString("\n")) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    fun words(s: String) = s.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    fun num(s: String) = s.replace(",", "").replace("$", "").trim().toDoubleOrNull()

    fun save() {
        val q = query.trim()
        val item: TrackedItem = existing.copy(
            query = q,
            matchWords = words(matchWords),
            excludeWords = words(excludeWords),
            targetPriceCad = num(target),
            minPriceCad = num(minPrice),
            dutyCategory = category,
            dutyRatePct = num(dutyPct),
            cusmaOrigin = cusma,
            includeUsSellers = includeUs,
            ignoreOutliers = outliers,
            watchUrls = urls.split('\n', ' ').map { it.trim() }.filter { it.startsWith("http") },
            // A different search makes the old offers meaningless.
            listings = if (existing.query != q) emptyList() else existing.listings,
        )
        vm.save(item) { onDone() }
    }

    Column(Modifier.fillMaxSize().background(P.c.paper)) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDone) { Icon(Icons.Rounded.Close, "Cancel", tint = P.c.ink) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { save() }, enabled = query.isNotBlank()) { Text("Save", color = P.c.accent, style = MaterialTheme.typography.labelLarge) }
        }
        Column(
            Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Edit", style = MaterialTheme.typography.headlineLarge, color = P.c.ink)
            Field("Product", query, { query = it })
            Field("Alert me at or below (CAD, all-in)", target, { target = it }, KeyboardType.Decimal)

            Group("Import")
            Overline("Kind of product")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DutyCategory.entries.forEach { c ->
                    Chip("${c.label.substringBefore(" (")} · ${"%.0f".format(c.defaultRatePct)}%", c == category) { category = c }
                }
            }
            Field("Custom duty % (optional)", dutyPct, { dutyPct = it }, KeyboardType.Decimal)
            Toggle("Include US stores", "Shown in CAD with duty, tax and fees.", includeUs) { includeUs = it }
            Toggle("Made in the US or Mexico", "No duty from US stores (CUSMA).", cusma) { cusma = it }

            Group("Matching")
            Field("Required words (optional)", matchWords, { matchWords = it }, hint = "Defaults to the model number in the product name")
            Field("Ignore titles containing", excludeWords, { excludeWords = it }, hint = "Comma-separated, e.g. refurbished, open box")
            Field("Ignore anything cheaper than (CAD)", minPrice, { minPrice = it }, KeyboardType.Decimal)
            Toggle("Skip suspiciously cheap results", "Usually accessories or a different product.", outliers) { outliers = it }

            Group("Product pages")
            Field("Links to watch, one per line", urls, { urls = it }, singleLine = false,
                hint = "Any store with a normal product page. Tip: Share → PriceHawk from your browser.")

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { confirmDelete = true }) { Text("Stop watching this item", color = P.c.up) }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Stop watching?") },
            text = { Text("${existing.query} and its price history will be removed.") },
            confirmButton = { TextButton(onClick = { vm.delete(existing.id); confirmDelete = false; onDeleted() }) { Text("Remove", color = P.c.up) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
            containerColor = P.c.card,
        )
    }
}

@Composable
fun Group(title: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall, color = P.c.ink, modifier = Modifier.padding(top = 18.dp))
}

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text,
    hint: String? = null,
    singleLine: Boolean = true,
    secret: Boolean = false,
) {
    Column {
        OutlinedTextField(
            value, onChange, label = { Text(label) }, singleLine = singleLine, minLines = if (singleLine) 1 else 3,
            keyboardOptions = KeyboardOptions(keyboardType = type),
            visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = P.c.ink, unfocusedBorderColor = P.c.hairline,
                focusedLabelColor = P.c.ink, unfocusedLabelColor = P.c.muted, cursorColor = P.c.accent,
                focusedContainerColor = P.c.card, unfocusedContainerColor = P.c.card,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = P.c.muted, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
    }
}

@Composable
fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = P.c.ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = P.c.muted)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = P.c.accent, checkedThumbColor = P.c.onAccent,
                uncheckedTrackColor = P.c.card, uncheckedBorderColor = P.c.hairline, uncheckedThumbColor = P.c.muted,
            ),
        )
    }
}
