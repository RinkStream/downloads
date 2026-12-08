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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.model.Province
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.sources.Sources

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.settings
    val context = LocalContext.current
    fun save(change: (UserSettings) -> UserSettings) = vm.saveSettings(change(s))

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Where you are")
            Picker("Province", s.province, Province.entries.toList(), { it.label }, { p -> save { it.copy(province = p) } }, Modifier.fillMaxWidth())
            Hint("Sets sales tax: ${"%.3f".format(s.province.totalRate * 100).trimEnd('0').trimEnd('.')}% in ${s.province.label}.")
            TextSetting("Postal code (first 3 characters)", s.postalCode, KeyboardType.Text) { v -> save { it.copy(postalCode = v.uppercase().take(7)) } }
            Hint("Used for Best Buy stock counts at stores near you.")

            Section("Checking and alerts")
            Picker(
                "Check every", s.checkIntervalHours, listOf(1, 2, 3, 6, 12, 24),
                { if (it == 1) "hour" else "$it hours" }, { h -> save { it.copy(checkIntervalHours = h) } },
                Modifier.fillMaxWidth(),
            )
            NumberSetting("Only alert for drops of at least ($)", s.minDropCad) { v -> save { it.copy(minDropCad = v ?: 0.0) } }
            NumberSetting("… and at least (%)", s.minDropPct) { v -> save { it.copy(minDropPct = v ?: 0.0) } }
            ToggleRow("Back-in-stock alerts", "When something sold out everywhere is available again.", s.notifyBackInStock) { b ->
                save { it.copy(notifyBackInStock = b) }
            }

            Section("US purchases")
            val fx = state.fx
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (fx != null) "1 USD = ${"%.4f".format(fx.usdCad)} CAD (${fx.source}, ${fx.asOf})" else "Exchange rate not fetched yet",
                    Modifier.weight(1f),
                )
                TextButton(onClick = { vm.refreshFx() }) { Text("Refresh") }
            }
            NumberSetting("Use my own USD→CAD rate (blank = live)", s.usdCadOverride, allowBlank = true) { v -> save { it.copy(usdCadOverride = v) } }
            NumberSetting("Card foreign exchange fee (%)", s.cardFxFeePct) { v -> save { it.copy(cardFxFeePct = v ?: 0.0) } }
            Hint("Most Canadian credit cards charge 2.5%. Set 0 for a no-FX-fee card.")
            NumberSetting("Courier brokerage fee estimate (CAD)", s.courierBrokerageCad) { v -> save { it.copy(courierBrokerageCad = v ?: 0.0) } }
            Hint("UPS/FedEx/DHL charge this when duties or taxes are owed and the store didn't prepay them.")
            NumberSetting("US shipping estimate when not listed (USD)", s.usShippingEstimateUsd) { v -> save { it.copy(usShippingEstimateUsd = v ?: 0.0) } }
            NumberSetting("Canadian shipping estimate when not listed (CAD)", s.caShippingEstimateCad) { v -> save { it.copy(caShippingEstimateCad = v ?: 0.0) } }
            ToggleRow(
                "Include provincial sales tax on imports",
                "BC, MB, SK and QC expect you to pay PST/QST on imports, and big US stores charge it at checkout.",
                s.pstOnImports,
            ) { b -> save { it.copy(pstOnImports = b) } }

            Section("Stores")
            Sources.all.forEach { src ->
                val configured = src.isConfigured(s)
                ToggleRow(
                    src.displayName,
                    if (!configured) "Needs a SerpApi key (below)" else src.country.label,
                    src.id !in s.disabledSources && configured,
                ) { on ->
                    save { it.copy(disabledSources = if (on) it.disabledSources - src.id else it.disabledSources + src.id) }
                }
            }
            TextSetting("SerpApi key (optional)", s.serpApiKey, KeyboardType.Password, secret = true) { v -> save { it.copy(serpApiKey = v.trim()) } }
            Hint(
                "Adds Google Shopping results: Walmart, Costco, Staples, The Source, Visions, London Drugs and many more. " +
                    "Get a free key at serpapi.com (250 searches a month: about 4 items checked twice a day)."
            )
            TextButton(onClick = { openUrl(context, "https://serpapi.com/users/sign_up") }) { Text("Get a SerpApi key") }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
}

/** A text field that saves when the value changes (kept locally while typing). */
@Composable
private fun TextSetting(label: String, value: String, type: KeyboardType, secret: Boolean = false, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        text,
        { text = it; onSave(it) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumberSetting(label: String, value: Double?, allowBlank: Boolean = false, onSave: (Double?) -> Unit) {
    fun fmt(v: Double?) = v?.let { if (it == Math.floor(it)) "%.0f".format(it) else it.toString() } ?: ""
    var text by remember { mutableStateOf(fmt(value)) }
    OutlinedTextField(
        text,
        { t ->
            text = t
            val v = t.replace(",", ".").replace("$", "").trim().toDoubleOrNull()
            if (v != null || (allowBlank && t.isBlank())) onSave(v)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}
