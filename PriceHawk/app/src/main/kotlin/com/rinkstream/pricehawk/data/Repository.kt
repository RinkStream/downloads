package com.rinkstream.pricehawk.data

import android.content.Context
import android.util.AtomicFile
import com.rinkstream.pricehawk.core.Alert
import com.rinkstream.pricehawk.core.FxService
import com.rinkstream.pricehawk.core.PriceChecker
import com.rinkstream.pricehawk.core.RedFlagDeals
import com.rinkstream.pricehawk.core.model.DealPost
import com.rinkstream.pricehawk.core.sources.SourceContext
import com.rinkstream.pricehawk.core.sources.Sources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import com.rinkstream.pricehawk.core.model.FxRate
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.core.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Result of searching one source on its own. */
data class SourceTest(val id: String, val name: String, val results: Int?, val matches: Int, val note: String)

@Serializable
data class AppState(
    val items: List<TrackedItem> = emptyList(),
    val settings: UserSettings = UserSettings(),
    val fx: FxRate? = null,
)

/** All app data, kept in one JSON file and exposed as a flow. */
class Repository private constructor(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }
    private val file = AtomicFile(File(context.filesDir, "pricehawk.json"))
    private val mutex = Mutex()
    private val http = Http()
    private val checker = PriceChecker(http)
    private val fxService = FxService(http)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** Item ids being checked right now (for spinners). */
    private val _checking = MutableStateFlow<Set<String>>(emptySet())
    val checking: StateFlow<Set<String>> = _checking.asStateFlow()

    private fun load(): AppState = runCatching {
        json.decodeFromString(AppState.serializer(), file.readFully().decodeToString())
    }.getOrDefault(AppState())

    private suspend fun mutate(change: (AppState) -> AppState) = mutex.withLock {
        val next = change(_state.value)
        _state.value = next
        withContext(Dispatchers.IO) {
            val out = file.startWrite()
            try {
                out.write(json.encodeToString(AppState.serializer(), next).encodeToByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
    }

    fun item(id: String): TrackedItem? = _state.value.items.firstOrNull { it.id == id }

    suspend fun saveItem(item: TrackedItem): TrackedItem {
        val toSave = if (item.id.isEmpty()) item.copy(id = UUID.randomUUID().toString(), createdAt = System.currentTimeMillis()) else item
        mutate { s ->
            val exists = s.items.any { it.id == toSave.id }
            s.copy(items = if (exists) s.items.map { if (it.id == toSave.id) toSave else it } else s.items + toSave)
        }
        return toSave
    }

    suspend fun updateItem(id: String, change: (TrackedItem) -> TrackedItem) =
        mutate { s -> s.copy(items = s.items.map { if (it.id == id) change(it) else it }) }

    suspend fun deleteItem(id: String) = mutate { s -> s.copy(items = s.items.filterNot { it.id == id }) }

    suspend fun saveSettings(settings: UserSettings) = mutate { it.copy(settings = settings) }

    /** Applies a change to the latest settings; returns (before, after). */
    suspend fun updateSettings(change: (UserSettings) -> UserSettings): Pair<UserSettings, UserSettings> {
        var before = _state.value.settings
        var after = before
        mutate { s -> before = s.settings; after = change(s.settings); s.copy(settings = after) }
        return before to after
    }

    /** Current USD→CAD: manual rate, else today's fetched rate (refreshed every 6 hours). */
    suspend fun usdCad(): Double {
        val s = _state.value
        s.settings.usdCadOverride?.let { return it }
        val fx = s.fx
        if (fx != null && System.currentTimeMillis() - fx.fetchedAt < 6 * 3600_000L) return fx.usdCad
        return runCatching { fxService.fetch() }
            .onSuccess { rate -> mutate { it.copy(fx = rate) } }
            .map { it.usdCad }
            .getOrElse { fx?.usdCad ?: FxService.FALLBACK_USD_CAD }
    }

    suspend fun refreshFx(): Result<FxRate> = runCatching { fxService.fetch() }.onSuccess { rate -> mutate { it.copy(fx = rate) } }

    private var dealFeed: List<DealPost>? = null
    private var dealFeedAt = 0L

    /** RedFlagDeals Hot Deals, fetched at most every 20 minutes. Null when off or unreachable. */
    private suspend fun deals(): List<DealPost>? {
        if (!_state.value.settings.rfdAlerts) return null
        val now = System.currentTimeMillis()
        if (dealFeed != null && now - dealFeedAt < 20 * 60_000L) return dealFeed
        return runCatching { RedFlagDeals.fetch(http) }.getOrNull()?.also { dealFeed = it; dealFeedAt = now } ?: dealFeed
    }

    /** Searches every store for a query without saving anything (for the "add item" preview). */
    suspend fun preview(item: TrackedItem): TrackedItem =
        checker.check(item.copy(id = "preview", history = emptyList()), _state.value.settings, usdCad()).item

    /** Products to pick from while typing in the Add screen. */
    suspend fun suggest(text: String): List<com.rinkstream.pricehawk.core.Suggestion> =
        com.rinkstream.pricehawk.core.Suggestions.suggest(text, SourceContext(http, _state.value.settings))

    /** Runs a search on each source separately, to show which stores answer from this phone. */
    suspend fun testSources(query: String): List<SourceTest> = coroutineScope {
        val settings = _state.value.settings
        val ctx = SourceContext(http, settings)
        val item = TrackedItem(id = "test", query = query)
        Sources.forSettings(settings).map { src ->
            async {
                if (!src.isConfigured(settings)) return@async SourceTest(src.id, src.displayName, null, 0, "Needs a key")
                val started = System.currentTimeMillis()
                val res = runCatching { withTimeout(40_000) { src.search(query, ctx) } }
                val ms = System.currentTimeMillis() - started
                res.fold(
                    { list -> SourceTest(src.id, src.displayName, list.size, PriceChecker.filterListings(item, list).size, "${ms / 100 / 10.0}s") },
                    { e -> SourceTest(src.id, src.displayName, null, 0, com.rinkstream.pricehawk.core.friendlyError(e)) },
                )
            }
        }.awaitAll()
    }

    /** Checks one item now; returns the alerts it raised. */
    suspend fun check(id: String): List<Alert> {
        val item = item(id) ?: return emptyList()
        _checking.update { it + id }
        try {
            val rate = usdCad()
            val result = checker.check(item, _state.value.settings, rate, dealFeed = deals())
            // Keep any edits the user made while the check was running.
            updateItem(id) { current ->
                current.copy(
                    lastChecked = result.item.lastChecked,
                    listings = result.item.listings,
                    errors = result.item.errors,
                    history = result.item.history,
                    deals = result.item.deals,
                )
            }
            return result.alerts
        } finally {
            _checking.update { it - id }
        }
    }

    suspend fun checkAll(): List<Alert> =
        _state.value.items.filterNot { it.paused }.flatMap { runCatching { check(it.id) }.getOrDefault(emptyList()) }

    companion object {
        @Volatile private var instance: Repository? = null
        fun get(context: Context): Repository =
            instance ?: synchronized(this) { instance ?: Repository(context.applicationContext).also { instance = it } }
    }
}
