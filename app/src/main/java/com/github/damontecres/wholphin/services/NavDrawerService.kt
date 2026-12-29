package com.github.damontecres.wholphin.services

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.github.damontecres.wholphin.data.ServerPreferencesDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.NavDrawerPinnedItem
import com.github.damontecres.wholphin.data.model.NavPinType
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.services.hilt.DefaultCoroutineScope
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.main.settings.Library
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.isServerUnreachable
import com.github.damontecres.wholphin.util.supportedCollectionTypes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.UserDto
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Long enough for everything that needs the libraries when the app starts */
private val LIBRARIES_REUSE = 30.seconds

/** Favorites had an entry of its own before My List. Whoever hid it doesn't want My List either. */
private const val OLD_FAVORITES_ID = "a_favorites"

/**
 * Puts the items in the order the user chose. One they haven't seen when they chose goes where it is by default: after
 * the same item as in this list.
 */
@VisibleForTesting
internal fun List<NavDrawerItem>.inOrderOf(pins: Map<String, NavDrawerPinnedItem>): List<NavDrawerItem> {
    // Items from before the order could be chosen have -1
    fun orderOf(item: NavDrawerItem) = pins[item.id]?.order?.takeIf { it >= 0 }
    val ordered = filter { orderOf(it) != null }.sortedBy { orderOf(it) }.toMutableList()
    forEachIndexed { index, item ->
        if (orderOf(item) == null) ordered.add(ordered.indexOf(getOrNull(index - 1)) + 1, item)
    }
    return ordered
}

/**
 * Gets the items to show in the nav drawer
 */
@Singleton
class NavDrawerService
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:DefaultCoroutineScope private val coroutineScope: CoroutineScope,
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val serverPreferencesDao: ServerPreferencesDao,
        private val seerrServerRepository: SeerrServerRepository,
        private val musicService: MusicService,
        private val savedStateStore: SavedStateStore,
    ) {
        private val _state = MutableStateFlow(NavDrawerItemState())
        val state: StateFlow<NavDrawerItemState> = _state

        private val librariesLock = Any()
        private var librariesRequest: LibrariesRequest? = null

        /** Counts the times the server answered with other libraries than the drawer shows */
        private val librariesChanges = MutableStateFlow(0)

        @VisibleForTesting
        internal var timeSource: TimeSource = TimeSource.Monotonic

        init {
            // Whoever signs in next, even if it's the same user again, gets a fresh answer
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(coroutineScope) { userId ->
                    synchronized(librariesLock) {
                        if (librariesRequest?.key?.userId != userId) librariesRequest = null
                    }
                }

            // Handle updating the nav drawer when the user changes
            combine(
                serverRepository.currentUserFlow,
                serverRepository.currentUserDtoFlow,
                seerrServerRepository.active,
                serverRepository.reconnects,
                librariesChanges,
            ) { user, userDto, discoverActive, _, _ ->
                Triple(user, userDto, discoverActive)
            }.collectLatestIn(coroutineScope) { (user, userDto, discoverActive) ->
                Timber.d(
                    "User updated: user=%s, userDto=%s, discoverActive=%s",
                    user?.id,
                    userDto?.id,
                    discoverActive,
                )
                try {
                    if (user != null && userDto != null && user.id == userDto.id) {
                        updateNavDrawer(user, userDto, discoverActive)
                    } else {
                        _state.update { NavDrawerItemState() }
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Error updating nav drawer")
                    serverRepository.reportFailure(ex)
                    if (!ex.isServerUnreachable) showToast(context, "Error fetching user's views")
                }
            }

            // Handle when music is actively playing or not
            coroutineScope.launchDefault {
                musicService.state.collectLatest { music ->
                    Timber.v("MusicService updated")
                    when (music.status) {
                        NowPlayingStatus.PLAYING -> {
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = true,
                                    nowPlayingTitle = music.currentItemTitle,
                                )
                            }
                        }

                        NowPlayingStatus.IDLE -> {
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = false,
                                    nowPlayingTitle = null,
                                )
                            }
                        }

                        NowPlayingStatus.PAUSED -> {
                            delay(2.hours)
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = false,
                                    nowPlayingTitle = null,
                                )
                            }
                        }
                    }
                }
            }
        }

        /**
         * Ask the server for the libraries, so that one that appeared since shows up in the drawer, such as Playlists
         * once there is a first playlist
         */
        fun refresh() {
            coroutineScope.launchDefault {
                val userDto = serverRepository.currentUserDto ?: return@launchDefault
                try {
                    getAllUserLibraries(userDto.id, userDto.tvAccess)
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    // The drawer keeps what it has
                    Timber.w(ex, "Could not refresh the libraries")
                }
            }
        }

        /** Makes the drawer load again if it already shows something else for this user */
        private fun noticeChanges(
            userId: UUID,
            libraries: List<Library>,
        ) {
            val shown = state.value.allLibraries
            if (userId == serverRepository.current.value?.user?.id && shown.isNotEmpty() && shown != libraries) {
                librariesChanges.update { it + 1 }
            }
        }

        /**
         * Get all the libraries the user has access to
         *
         * Callers within a short time share one answer from the server, because the drawer and the home page both need it
         * when the app starts.
         *
         * @param refresh whether to always ask the server
         */
        suspend fun getAllUserLibraries(
            userId: UUID,
            tvAccess: Boolean,
            refresh: Boolean = false,
        ): List<Library> {
            val key = LibrariesKey(userId, tvAccess, serverRepository.currentServer?.id, serverRepository.reconnects.value)
            val request =
                synchronized(librariesLock) {
                    librariesRequest?.takeIf { !refresh && it.key == key && it.isUsable }
                        ?: LibrariesRequest(key).also { librariesRequest = it }
                }
            return request.libraries.await()
        }

        private data class LibrariesKey(
            val userId: UUID,
            val tvAccess: Boolean,
            val serverId: UUID?,
            val reconnects: Int,
        )

        /** Runs in the service's scope, because whoever asked first may be cancelled while others wait for the answer */
        private inner class LibrariesRequest(
            val key: LibrariesKey,
        ) {
            @Volatile
            private var answered: TimeMark? = null

            val libraries: Deferred<List<Library>> =
                coroutineScope.async {
                    fetchLibraries(key.userId, key.tvAccess).also {
                        answered = timeSource.markNow()
                        noticeChanges(key.userId, it)
                    }
                }

            /** Still waiting for the server, or answered recently. A failure isn't kept. */
            val isUsable: Boolean
                get() = !libraries.isCancelled && answered?.let { it.elapsedNow() < LIBRARIES_REUSE } != false
        }

        private suspend fun CoroutineScope.fetchLibraries(
            userId: UUID,
            tvAccess: Boolean,
        ): List<Library> {
            val userViews =
                async {
                    api.userViewApi
                        .getUserViews(userId = userId)
                        .content.items
                }
            val recordingFolders =
                if (tvAccess) {
                    try {
                        api.liveTvApi
                            .getRecordingFolders(userId = userId)
                            .content.items
                            .map { it.id }
                            .toSet()
                    } catch (ex: InvalidStatusException) {
                        if (ex.status == 401 || ex.status == 403) {
                            Timber.w("Got HTTP %s querying for recording folders", ex.status)
                            emptySet()
                        } else {
                            throw ex
                        }
                    }
                } else {
                    emptySet()
                }
            return userViews
                .await()
                .filter { it.collectionType in supportedCollectionTypes || it.id in recordingFolders }
                .map {
                    Library(
                        itemId = it.id,
                        name = it.name ?: "",
                        type = it.type,
                        collectionType = it.collectionType ?: CollectionType.UNKNOWN,
                        isRecordingFolder = it.id in recordingFolders,
                    )
                }
        }

        /**
         * Get the libraries that the user has not "pinned". These will show in the More section.
         */
        suspend fun getFilteredUserLibraries(
            user: JellyfinUser,
            tvAccess: Boolean,
        ): List<Library> {
            val pins =
                serverPreferencesDao
                    .getNavDrawerPinnedItems(user)
                    .associateBy { it.itemId }
            val libraries =
                getAllUserLibraries(user.id, tvAccess)
                    .filterNot { pins[ServerNavDrawerItem.getId(it.itemId)]?.type == NavPinType.UNPINNED }
            return libraries
        }

        /**
         * Update the current state of the nav drawer items
         */
        suspend fun updateNavDrawer(
            user: JellyfinUser,
            userDto: ServerUserConfig,
            discoverActive: Boolean,
        ) {
            if (state.value.allLibraries.isEmpty()) {
                // Avrana: don't wait for the server, which may not even be reachable
                savedStateStore.getLibraries(user.id)?.let { showLibraries(user, it, discoverActive) }
            }
            val libraries = getAllUserLibraries(user.id, userDto.tvAccess)
            showLibraries(user, libraries, discoverActive)
            savedStateStore.saveLibraries(user.id, libraries)
        }

        private suspend fun showLibraries(
            user: JellyfinUser,
            allLibraries: List<Library>,
            discoverActive: Boolean,
        ) {
            val libraries =
                allLibraries
                    // They are part of My List
                    .filter { it.collectionType != CollectionType.PLAYLISTS }
                    .map {
                        val destination =
                            if (it.isRecordingFolder) {
                                Destination.Recordings(it.itemId)
                            } else {
                                Destination.MediaItem(
                                    it.itemId,
                                    it.type,
                                    it.collectionType,
                                )
                            }
                        ServerNavDrawerItem(
                            itemId = it.itemId,
                            name = it.name,
                            destination = destination,
                            type = it.collectionType,
                        )
                    }
            val defaultItems =
                buildList {
                    addAll(libraries)
                    add(NavDrawerItem.MyList)
                    if (discoverActive) add(NavDrawerItem.Discover)
                }

            val navDrawerPins =
                withContext(WholphinDispatchers.IO) {
                    serverPreferencesDao.getNavDrawerPinnedItems(user).associateBy { it.itemId }
                }

            // Items the user doesn't have access to anymore are skipped
            val allItems = defaultItems.inOrderOf(navDrawerPins)
            val (items, moreItems) =
                allItems.partition {
                    val pin = navDrawerPins[it.id] ?: if (it == NavDrawerItem.MyList) navDrawerPins[OLD_FAVORITES_ID] else null
                    // Assume pinned if unknown
                    pin?.type != NavPinType.UNPINNED
                }

            _state.update {
                it.copy(
                    items = items,
                    moreItems = moreItems,
                    allItems = allItems,
                    allLibraries = allLibraries,
                )
            }
        }
    }

data class NavDrawerItemState(
    val items: List<NavDrawerItem> = emptyList(),
    val moreItems: List<NavDrawerItem> = emptyList(),
    /** Both of the above, in the order the user chose */
    val allItems: List<NavDrawerItem> = emptyList(),
    val nowPlayingEnabled: Boolean = false,
    val nowPlayingTitle: String? = null,
    val allLibraries: List<Library> = emptyList(),
)

val UserDto.tvAccess: Boolean get() = policy?.enableLiveTvAccess == true
