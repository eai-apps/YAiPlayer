// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the station list shows: a genre, the site's collections, the favourites, or a search. */
sealed interface RadioMode {
    data class Genre(val genre: RadioGenre) : RadioMode
    data object Collections : RadioMode
    /** One of the site's collections. */
    data class Collection(val id: String) : RadioMode
    /** The page of all countries by part of the world. */
    data object Countries : RadioMode
    data object Favorites : RadioMode
    data class Search(val query: String) : RadioMode
    /** Sign-in to the YAiPlay Radio account: favourites shared with the site and the user's other devices. */
    data object Account : RadioMode
    /** «Моя страна»: the most listened stations of one country (ISO code), as on the site. */
    data class Country(val code: String) : RadioMode
}

/** A page above the radio's first one. */
data class RadioPage(val mode: RadioMode, val title: String)

/** What the first page shows besides the fixed shelves. */
data class RadioHome(
    val popular: List<RadioStation> = emptyList(),
    val country: List<RadioStation> = emptyList(),
    val collections: List<RadioCollection> = emptyList(),
)

/** The radio screen's state, shared by the TV and the phone. */
class RadioViewModel(app: Application) : AndroidViewModel(app) {
    val repository = RadioRepository(app)
    /** The app-wide radio player: it outlives this screen and plays on in the background (owner 12.11). */
    val player = RadioPlayer.get(app)

    private val _mode = MutableStateFlow<RadioMode>(RadioMode.Genre(RadioGenres.all.first()))
    val mode: StateFlow<RadioMode> = _mode.asStateFlow()
    private val _stations = MutableStateFlow<List<RadioStation>>(emptyList())
    val stations: StateFlow<List<RadioStation>> = _stations.asStateFlow()
    private val _collections = MutableStateFlow<List<RadioCollection>>(emptyList())
    val collections: StateFlow<List<RadioCollection>> = _collections.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()
    private val _home = MutableStateFlow(RadioHome())
    val home: StateFlow<RadioHome> = _home.asStateFlow()
    private var homeJob: Job? = null
    private val _pages = MutableStateFlow<List<RadioPage>>(emptyList())
    /** The pages opened one over another; empty = the first page. */
    val pages: StateFlow<List<RadioPage>> = _pages.asStateFlow()
    /** Page → the cover opened there last, for the cursor's way back. */
    val places = HashMap<String, String>()
    private var job: Job? = null
    private var syncJob: Job? = null

    /** Signed-in login, or null. */
    val account: StateFlow<String?> get() = repository.account
    private val _busy = MutableStateFlow(false)
    /** A sign-in or a manual sync is running. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _failure = MutableStateFlow<RadioSync.Failure?>(null)
    /** Why the last sign-in or manual sync failed; null = it did not. */
    val failure: StateFlow<RadioSync.Failure?> = _failure.asStateFlow()

    init {
        loadHome()
        // Signed in on this device: take what changed on the others.
        if (repository.account.value != null) viewModelScope.launch { repository.syncNow() }
        // A sync may change the favourites while they are on screen.
        viewModelScope.launch {
            repository.favorites.collect { if (_mode.value == RadioMode.Favorites) _stations.value = it }
        }
    }

    fun signIn(login: String, password: String, create: Boolean) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _failure.value = repository.signIn(login, password, create)
            _busy.value = false
        }
    }

    fun signOut() {
        _failure.value = null
        repository.signOut()
    }

    fun syncNow() {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _failure.value = if (repository.syncNow()) null else RadioSync.Failure.NETWORK
            _busy.value = false
        }
    }

    fun select(mode: RadioMode) {
        _mode.value = mode
        load(mode)
    }

    /** The shelves of the first page; what loaded once stays, what failed is asked again at the next opening. */
    fun loadHome() {
        if (homeJob?.isActive == true) return
        homeJob = viewModelScope.launch {
            val have = _home.value
            if (have.popular.isEmpty()) launch { runCatching { repository.search(RadioGenres.all.first().tag) }.onSuccess { l -> _home.update { it.copy(popular = l.take(SHELF)) } } }
            if (have.country.isEmpty()) launch { runCatching { repository.search(null, null, myCountry()) }.onSuccess { l -> _home.update { it.copy(country = l.take(SHELF)) } } }
            if (have.collections.isEmpty()) launch { val c = repository.collections(); if (c.isNotEmpty()) _home.update { it.copy(collections = c) } }
        }
    }

    fun open(mode: RadioMode, title: String) {
        _pages.value = _pages.value + RadioPage(mode, title)
        select(mode)
    }

    /** One page back; false on the first page. */
    fun back(): Boolean {
        val pages = _pages.value
        if (pages.isEmpty()) return false
        _pages.value = pages.dropLast(1)
        pages.dropLast(1).lastOrNull()?.let { select(it.mode) } ?: job?.cancel()
        return true
    }

    fun search(query: String) {
        job?.cancel()
        if (query.isBlank()) {
            _pages.value = _pages.value.filterNot { it.mode is RadioMode.Search }
            _pages.value.lastOrNull()?.let { select(it.mode) }
            return
        }
        job = viewModelScope.launch {
            delay(400) // typing: ask once the user pauses
            val found = RadioMode.Search(query.trim())
            _mode.value = found
            _pages.value = _pages.value.filterNot { it.mode is RadioMode.Search } + RadioPage(found, query.trim())
            fetch { repository.search(null, query.trim()) }
        }
    }

    fun retry() = load(_mode.value)

    /** «Мне повезёт» (as on the site): a random station from the world top; false when the list could not load. */
    fun lucky(onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val top = runCatching { repository.search(RadioGenres.all.first().tag) }.getOrDefault(emptyList())
            val pick = top.take(80).randomOrNull()
            if (pick != null) player.play(pick)
            onDone(pick != null)
        }
    }

    /** The phone's or TV box's own country, for «Моя страна». */
    fun myCountry(): String = (java.util.Locale.getDefault().country.takeIf { it.length == 2 } ?: "DE").uppercase()

    private fun load(mode: RadioMode) {
        job?.cancel()
        job = viewModelScope.launch {
            when (mode) {
                is RadioMode.Genre -> fetch { repository.search(mode.genre.tag) }
                is RadioMode.Search -> fetch { repository.search(null, mode.query) }
                is RadioMode.Country -> fetch { repository.search(null, null, mode.code) }
                RadioMode.Account, RadioMode.Countries -> {
                    _loading.value = false
                    _failed.value = false
                    _failure.value = null
                }
                RadioMode.Favorites -> {
                    _failed.value = false
                    _stations.value = repository.favorites.value
                }
                is RadioMode.Collection -> {
                    _loading.value = false
                    _failed.value = false
                    _stations.value = _home.value.collections.firstOrNull { it.id == mode.id }?.stations.orEmpty()
                }
                RadioMode.Collections -> {
                    _loading.value = true
                    _failed.value = false
                    val c = repository.collections()
                    _collections.value = c
                    _stations.value = c.flatMap { it.stations }.distinctBy { it.id }
                    _failed.value = c.isEmpty()
                    _loading.value = false
                }
            }
        }
    }

    private suspend fun fetch(block: suspend () -> List<RadioStation>) {
        _loading.value = true
        _failed.value = false
        _stations.value = emptyList() // never the last page's stations under this page's title
        val result = runCatching { block() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive() // left meanwhile: another page loads now
        _stations.value = result.getOrDefault(emptyList())
        _failed.value = result.isFailure
        _loading.value = false
    }

    fun toggleFavorite(s: RadioStation) {
        repository.toggleFavorite(s)
        if (_mode.value == RadioMode.Favorites) _stations.value = repository.favorites.value
        // Like the site: send changes after a short pause, so several taps go as one.
        if (repository.account.value != null) {
            syncJob?.cancel()
            syncJob = viewModelScope.launch {
                delay(2_000)
                repository.syncNow()
            }
        }
    }

    private companion object { const val SHELF = 30 }
}
