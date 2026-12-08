package com.rinkstream.pricehawk.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rinkstream.pricehawk.core.model.TrackedItem
import com.rinkstream.pricehawk.core.model.UserSettings
import com.rinkstream.pricehawk.data.Repository
import com.rinkstream.pricehawk.work.Notifier
import com.rinkstream.pricehawk.work.Scheduler
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repository.get(app)
    val state = repo.state
    val checking = repo.checking

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    fun checkNow(id: String) = viewModelScope.launch {
        val alerts = runCatching { repo.check(id) }.getOrElse {
            _messages.tryEmit("Check failed: ${it.message}")
            emptyList()
        }
        Notifier.show(getApplication(), alerts)
    }

    fun checkAll() = viewModelScope.launch {
        val alerts = repo.checkAll()
        Notifier.show(getApplication(), alerts)
    }

    /** Saves the item and runs its first check. */
    fun save(item: TrackedItem, onSaved: (String) -> Unit) = viewModelScope.launch {
        val saved = repo.saveItem(item)
        onSaved(saved.id)
        checkNow(saved.id)
    }

    fun delete(id: String) = viewModelScope.launch { repo.deleteItem(id) }

    fun togglePause(id: String) = viewModelScope.launch { repo.updateItem(id) { it.copy(paused = !it.paused) } }

    fun hideListing(id: String, url: String) = viewModelScope.launch {
        repo.updateItem(id) { item ->
            item.copy(
                hiddenUrls = (item.hiddenUrls + url).distinct(),
                listings = item.listings.filterNot { it.listing.url == url },
                watchUrls = item.watchUrls - url,
            )
        }
    }

    fun unhideAll(id: String) = viewModelScope.launch {
        repo.updateItem(id) { it.copy(hiddenUrls = emptyList()) }
        checkNow(id)
    }

    fun saveSettings(settings: UserSettings) = viewModelScope.launch {
        val old = state.value.settings
        repo.saveSettings(settings)
        if (old.checkIntervalHours != settings.checkIntervalHours) {
            Scheduler.schedule(getApplication(), settings.checkIntervalHours, replace = true)
        }
    }

    fun refreshFx() = viewModelScope.launch {
        repo.refreshFx().onFailure { _messages.tryEmit("Couldn't get the exchange rate: ${it.message}") }
    }
}
