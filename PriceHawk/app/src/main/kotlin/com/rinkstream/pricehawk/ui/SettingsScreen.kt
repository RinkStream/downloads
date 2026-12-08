package com.rinkstream.pricehawk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rinkstream.pricehawk.core.model.Province
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.sources.Sources
import com.rinkstream.pricehawk.data.SourceTest
import kotlinx.coroutines.launch

@Composable
private fun Screen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(P.c.paper)) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = P.c.ink) }
        }
        Column(
            Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.displaySmall, color = P.c.ink)
            content()
            Spacer(Modifier.height(40.dp))
        }
    }
}

/** A number field that keeps what you type and saves valid values as you go. */
@Composable
private fun NumberField(label: String, value: Double?, hint: String? = null, allowBlank: Boolean = false, onSave: (Double?) -> Unit) {
    var text by remember { mutableStateOf(value?.let { if (it == Math.floor(it)) "%.0f".format(it) else it.toString() } ?: "") }
    Field(label, text, { t ->
        text = t
        val v = t.replace(",", ".").replace("$", "").replace("%", "").trim().toDoubleOrNull()
        if (v != null || (allowBlank && t.isBlank())) onSave(v)
    }, KeyboardType.Decimal, hint)
}

@Composable
private fun TextSetting(label: String, value: String, hint: String? = null, secret: Boolean = false, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    Field(label, text, { text = it; onSave(it.trim()) }, hint = hint, secret = secret)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit, onSources: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.settings
    fun save(change: (UserSettings) -> UserSettings) = vm.updateSettings(change)

    Screen("Settings", onBack) {
        Group("Delivered to")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Province.entries.forEach { p -> Chip(p.name, p == s.province) { save { it.copy(province = p) } } }
        }
        Text(
            "${s.province.label}: ${"%.3f".format(s.province.totalRate * 100).trimEnd('0').trimEnd('.')}% sales tax",
            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
        )
        TextSetting("Postal code", s.postalCode, "For Best Buy stock at stores near you") { v -> save { it.copy(postalCode = v.uppercase().take(7)) } }

        Group("Checking")
        Overline("Check prices every")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 6, 12, 24).forEach { h -> Chip(if (h == 1) "Hour" else "${h}h", h == s.checkIntervalHours) { save { it.copy(checkIntervalHours = h) } } }
        }
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onSources).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Stores & sources", style = MaterialTheme.typography.bodyLarge, color = P.c.ink)
                val on = Sources.forSettings(s).count { it.id !in s.disabledSources && it.isConfigured(s) }
                Text("$on searching · keys, extra stores, test", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = P.c.muted)
        }

        Group("Alerts")
        NumberField("Only for drops of at least ($)", s.minDropCad) { v -> save { it.copy(minDropCad = v ?: 0.0) } }
        NumberField("… and at least (%)", s.minDropPct) { v -> save { it.copy(minDropPct = v ?: 0.0) } }
        Toggle("Back in stock", "When something sold out everywhere returns.", s.notifyBackInStock) { b -> save { it.copy(notifyBackInStock = b) } }
        Toggle("RedFlagDeals posts", "When a Hot Deals thread mentions an item you watch.", s.rfdAlerts) { b -> save { it.copy(rfdAlerts = b) } }

        Group("Buying from the US")
        val fx = state.fx
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (fx != null) "US$1 = ${"%.4f".format(fx.usdCad)} CAD" else "Exchange rate not loaded yet",
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR), color = P.c.ink,
                )
                if (fx != null) Text("${fx.source}, ${fx.asOf}", style = MaterialTheme.typography.bodySmall, color = P.c.muted)
            }
            TextButton(onClick = { vm.refreshFx() }) { Text("Refresh", color = P.c.accent) }
        }
        NumberField("Use my own rate (blank = live)", s.usdCadOverride, allowBlank = true) { v -> save { it.copy(usdCadOverride = v) } }
        NumberField("Card foreign exchange fee (%)", s.cardFxFeePct, "Most cards charge 2.5%. Use 0 for a no-FX-fee card.") { v -> save { it.copy(cardFxFeePct = v ?: 0.0) } }
        NumberField("Courier brokerage (CAD)", s.courierBrokerageCad, "Charged by UPS/FedEx/DHL when duty or tax is owed at the border.") { v -> save { it.copy(courierBrokerageCad = v ?: 0.0) } }
        NumberField("US shipping if not listed (USD)", s.usShippingEstimateUsd) { v -> save { it.copy(usShippingEstimateUsd = v ?: 0.0) } }
        NumberField("Canadian shipping if not listed (CAD)", s.caShippingEstimateCad) { v -> save { it.copy(caShippingEstimateCad = v ?: 0.0) } }
        Toggle("Add PST/QST on imports", "BC, MB, SK and QC expect it; big US stores charge it at checkout.", s.pstOnImports) { b -> save { it.copy(pstOnImports = b) } }

        Spacer(Modifier.height(16.dp))
        Text(
            "Typefaces: Instrument Sans and Fraunces (SIL Open Font License).",
            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
        )
    }
}

@Composable
fun SourcesScreen(vm: AppViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var testQuery by remember { mutableStateOf(state.items.firstOrNull()?.query ?: "Ninja ES601C") }
    var testing by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SourceTest>>(emptyList()) }
    var newStore by remember { mutableStateOf("") }
    fun save(change: (UserSettings) -> UserSettings) = vm.updateSettings(change)

    Screen("Sources", onBack) {
        Text(
            "Where PriceHawk looks. Free stores work out of the box; free API keys add many more stores at once.",
            style = MaterialTheme.typography.bodyMedium, color = P.c.ink2,
        )

        Group("Stores")
        Sources.forSettings(s).forEach { src ->
            val configured = src.isConfigured(s)
            val test = results.firstOrNull { it.id == src.id }
            Toggle(
                src.displayName,
                when {
                    !configured -> "Add a key below to use"
                    test != null && test.results == null -> "✕ ${test.note}"
                    test != null -> "✓ ${test.results} results, ${test.matches} matching · ${test.note}"
                    else -> src.country.label
                },
                src.id !in s.disabledSources && configured,
            ) { on -> save { it.copy(disabledSources = if (on) it.disabledSources - src.id else it.disabledSources + src.id) } }
        }

        Group("Test from this phone")
        Text(
            "Some stores block automated checks from some networks. This searches each one so you can see which answer.",
            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
        )
        Field("Search for", testQuery, { testQuery = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (testing) "Testing…" else "Test all stores", primary = true, enabled = !testing && testQuery.isNotBlank()) {
                testing = true
                scope.launch { results = vm.repo.testSources(testQuery.trim()); testing = false }
            }
            if (testing) { Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 1.5.dp, color = P.c.accent) }
        }

        Group("More stores (free keys)")
        KeyBlock(
            "Serper.dev — Google Shopping",
            "2,500 free searches. Adds Walmart, Costco, Staples, Canadian Tire, Visions, London Drugs and more.",
            "Get a key", "https://serper.dev/signup",
        ) { TextSetting("Serper API key", s.serperKey, secret = true) { v -> save { it.copy(serperKey = v) } } }
        KeyBlock(
            "SerpApi — Google Shopping",
            "250 free searches a month. Same coverage as Serper; use either.",
            "Get a key", "https://serpapi.com/users/sign_up",
        ) { TextSetting("SerpApi key", s.serpApiKey, secret = true) { v -> save { it.copy(serpApiKey = v) } } }
        KeyBlock(
            "eBay",
            "Free developer account. New, buy-it-now listings that ship to Canada, from Canadian and US sellers. " +
                "Create an app, then copy its Production App ID and Cert ID.",
            "eBay developers", "https://developer.ebay.com/my/keys",
        ) {
            TextSetting("App ID (Client ID)", s.ebayClientId) { v -> save { it.copy(ebayClientId = v) } }
            Spacer(Modifier.height(8.dp))
            TextSetting("Cert ID (Client Secret)", s.ebayClientSecret, secret = true) { v -> save { it.copy(ebayClientSecret = v) } }
        }

        Group("Add a Shopify store")
        Text(
            "Many Canadian shops run on Shopify. Add one by its web address and PriceHawk will search it too.",
            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
        )
        s.extraShopifyStores.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(P.c.accent))
                Spacer(Modifier.width(10.dp))
                Text(d, style = MaterialTheme.typography.bodyLarge, color = P.c.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = { save { it.copy(extraShopifyStores = it.extraShopifyStores - d) } }) { Text("Remove", color = P.c.up) }
            }
        }
        Field("Store address", newStore, { newStore = it }, KeyboardType.Uri, hint = "e.g. www.example.ca")
        PillButton("Add store", enabled = newStore.contains('.')) {
            val d = newStore.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
            save { it.copy(extraShopifyStores = (it.extraShopifyStores + d).distinct()) }
            newStore = ""
        }

        Group("Not searched automatically")
        Text(
            "Canada Computers, Costco, Walmart and others load their search results in ways PriceHawk can't read directly. " +
                "Add their product pages as links on an item (Edit → Product pages), or use a Google Shopping key above.",
            style = MaterialTheme.typography.bodySmall, color = P.c.muted,
        )
        TextButton(onClick = { openUrl(context, "https://forums.redflagdeals.com/hot-deals-f9/") }) {
            Text("RedFlagDeals Hot Deals is watched for you (no key needed)", color = P.c.accent)
        }
    }
}

@Composable
private fun KeyBlock(title: String, body: String, linkText: String, url: String, fields: @Composable () -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = P.c.ink)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = P.c.ink2)
            Spacer(Modifier.height(12.dp))
            fields()
            Text(
                "$linkText →", style = MaterialTheme.typography.labelLarge, color = P.c.accent,
                modifier = Modifier.padding(top = 10.dp).clickable { openUrl(context, url) },
            )
        }
    }
}
