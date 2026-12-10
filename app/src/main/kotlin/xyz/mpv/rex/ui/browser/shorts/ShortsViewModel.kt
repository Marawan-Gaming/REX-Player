package xyz.mpv.rex.ui.browser.shorts

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import xyz.mpv.rex.database.dao.ShortsMediaDao
import xyz.mpv.rex.database.entities.ShortsMediaEntity
import xyz.mpv.rex.database.repository.VideoMetadataCacheRepository
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.media.ShortsDiscoveryOps
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.random.Random

enum class ShortsTab {
    FOR_YOU,
    LIKES,
    FAVORITES
}

class ShortsViewModel(
    application: Application
) : AndroidViewModel(application), KoinComponent {

    private val shortsMediaDao: ShortsMediaDao by inject()
    private val browserPreferences: BrowserPreferences by inject()
    private val metadataCache: VideoMetadataCacheRepository by inject()

    private val favoritesPrefs = application.getSharedPreferences(PREFS_FAVORITES, Context.MODE_PRIVATE)

    private val _shorts = MutableStateFlow<List<Video>>(sessionAllShorts ?: emptyList())
    val shorts: StateFlow<List<Video>> = _shorts.asStateFlow()

    private val _isLoading = MutableStateFlow(sessionAllShorts == null)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _totalShortsCount = MutableStateFlow(sessionAllShorts?.size ?: 0)
    val totalShortsCount: StateFlow<Int> = _totalShortsCount.asStateFlow()

    private val _activeTab = MutableStateFlow(sessionActiveTab)
    val activeTab: StateFlow<ShortsTab> = _activeTab.asStateFlow()

    val lovedPaths: StateFlow<Set<String>> = shortsMediaDao.observeAllShortsMedia()
        .map { list -> list.filter { it.isLoved }.map { it.path }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _favoritePaths = MutableStateFlow(
        favoritesPrefs.getStringSet(KEY_FAVORITE_PATHS, emptySet())?.toSet() ?: emptySet()
    )
    val favoritePaths: StateFlow<Set<String>> = _favoritePaths.asStateFlow()

    val blockedPaths: StateFlow<Set<String>> = shortsMediaDao.observeAllShortsMedia()
        .map { list -> list.filter { it.isBlocked }.map { it.path }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val autoSwipe: StateFlow<Boolean> = browserPreferences.autoSwipeShorts.changes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), browserPreferences.autoSwipeShorts.get())

    private val _currentSpeed = MutableStateFlow(1.0)
    val currentSpeed: StateFlow<Double> = _currentSpeed.asStateFlow()

    private var currentLoadedBlockedOnly: Boolean? = null
    private var loadJob: Job? = null

    fun selectTab(tab: ShortsTab) {
        sessionActiveTab = tab
        _activeTab.value = tab
    }

    fun savePageForTab(tab: ShortsTab, page: Int) {
        sessionPageByTab[tab] = page.coerceAtLeast(0)
    }

    fun getSavedPageForTab(tab: ShortsTab): Int {
        return sessionPageByTab[tab] ?: 0
    }

    fun getDisplayedShorts(blockedOnly: Boolean): List<Video> {
        val all = _shorts.value
        if (blockedOnly) return all
        return when (_activeTab.value) {
            ShortsTab.FOR_YOU -> all
            ShortsTab.LIKES -> all.filter { lovedPaths.value.contains(it.path) }
            ShortsTab.FAVORITES -> all.filter { _favoritePaths.value.contains(it.path) }
        }
    }

    fun loadShorts(initialVideoPath: String? = null, blockedOnly: Boolean = false, forceRefresh: Boolean = false) {
        if (!forceRefresh && !blockedOnly && initialVideoPath == null && sessionAllShorts != null) {
            val cached = sessionAllShorts!!
            currentLoadedBlockedOnly = false
            _shorts.value = cached
            _totalShortsCount.value = cached.size
            _isLoading.value = false
            return
        }

        if (!forceRefresh && _shorts.value.isNotEmpty() && currentLoadedBlockedOnly == blockedOnly && initialVideoPath == null) {
            _isLoading.value = false
            return
        }

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _isLoading.value = true
            currentLoadedBlockedOnly = blockedOnly
            _shorts.value = emptyList()
            _totalShortsCount.value = 0

            if (forceRefresh) {
                sessionAllShorts = null
                sessionPageByTab.clear()
                browserPreferences.lastWatchedShortPath.set("")
            }

            if (initialVideoPath != null) {
                selectTab(ShortsTab.FOR_YOU)
                sessionPageByTab[ShortsTab.FOR_YOU] = 0
            }

            try {
                if (blockedOnly) {
                    val blockedShorts = loadBlockedShorts()
                    _totalShortsCount.value = blockedShorts.size
                    _shorts.value = blockedShorts
                    return@launch
                }

                val received = mutableListOf<Video>()
                var requestedInitial: Video? = null

                ShortsDiscoveryOps.discoverShortsProgressively(
                    getApplication(),
                    shortsMediaDao,
                    metadataCache,
                    browserPreferences,
                ).collect { video ->
                    if (initialVideoPath != null && video.path == initialVideoPath) {
                        requestedInitial = video
                    } else {
                        received.add(video)
                    }
                }

                val random = Random(System.nanoTime())
                val shuffled = received.shuffled(random)
                val ordered
