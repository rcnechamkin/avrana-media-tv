package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.ui.toServerString
import com.github.damontecres.wholphin.util.DiscoverRequestType
import com.github.damontecres.wholphin.util.KnownTitle
import com.github.damontecres.wholphin.util.TitleSuggestions
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Avrana: suggests titles while a search is being typed.
 *
 * The names of everything in the user's library are kept on the device, so most suggestions need no network.
 * Titles that aren't on the server come from the saved Discover rows and from Discover searches as they are made.
 */
@Singleton
class SearchSuggestionService
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val discoverCache: DiscoverCache,
        private val keyValueService: KeyValueService,
    ) {
        private val json = Json { ignoreUnknownKeys = true }
        private val mutex = Mutex()

        private class Titles(
            val userId: UUID,
            val library: List<KnownTitle>,
            val fetchedAt: Long,
        )

        @Volatile
        private var titles: Titles? = null

        /** Titles found online, newest search first */
        @Volatile
        private var online: Pair<UUID, List<KnownTitle>>? = null

        /** Loads the titles the suggestions are made from. Cheap to call whenever a search page opens. */
        suspend fun prepare() {
            val userId = serverRepository.currentUser?.id ?: return
            withContext(WholphinDispatchers.IO) {
                mutex.withLock {
                    if (online?.first != userId) {
                        online =
                            userId to
                            POPULAR_ROWS
                                .flatMap { discoverCache.get(userId, it)?.items.orEmpty() }
                                .mapNotNull { it.toKnownTitle() }
                    }
                    val saved = titles?.takeIf { it.userId == userId } ?: read(userId)?.also { titles = it }
                    if (saved != null && System.currentTimeMillis() - saved.fetchedAt < REFRESH_AFTER_MS) {
                        return@withLock
                    }
                    try {
                        val names = fetchLibrary(userId)
                        titles = Titles(userId, names.map { KnownTitle(it, true) }, System.currentTimeMillis())
                        write(userId, names)
                        Timber.d("Loaded %s titles for search suggestions", names.size)
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        // The older list, if any, still works
                        Timber.w(ex, "Error loading titles for search suggestions")
                    }
                }
            }
        }

        private suspend fun fetchLibrary(userId: UUID): List<String> =
            api.libraryApi
                .getItems(
                    GetItemsRequest(
                        userId = userId,
                        recursive = true,
                        includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
                        fields = emptyList(),
                        enableImages = false,
                        enableUserData = false,
                        enableTotalRecordCount = false,
                    ),
                ).content
                .items
                .mapNotNull { it.name }
                .distinct()

        /** Remember what an online search found, so that the next letters can be matched without waiting for it */
        fun addOnline(items: List<DiscoverItem>) {
            val userId = serverRepository.currentUser?.id ?: return
            val known = online?.takeIf { it.first == userId }?.second.orEmpty()
            online = userId to (items.mapNotNull { it.toKnownTitle() } + known).distinct().take(MAX_ONLINE)
        }

        suspend fun suggest(
            query: String,
            includeLibrary: Boolean = true,
            includeOnline: Boolean = true,
        ): List<KnownTitle> =
            withContext(WholphinDispatchers.Default) {
                val userId = serverRepository.currentUser?.id ?: return@withContext emptyList()
                val library = titles?.takeIf { it.userId == userId }?.library.orEmpty().takeIf { includeLibrary }
                val others = online?.takeIf { it.first == userId }?.second.orEmpty().takeIf { includeOnline }
                TitleSuggestions.suggest(query, library.orEmpty().asSequence() + others.orEmpty().asSequence())
            }

        fun recentSearches(): Flow<List<String>> =
            serverRepository.currentUser?.id?.let {
                keyValueService.get(it, RECENT_KEY, emptyList<String>())
            } ?: flowOf(emptyList())

        /** Only for searches that were used, not for every pause while typing */
        suspend fun addRecentSearch(query: String) {
            val userId = serverRepository.currentUser?.id ?: return
            val text = query.trim()
            if (text.length < 2) return
            val recent = recentSearches().first()
            val updated = (listOf(text) + recent.filterNot { it.equals(text, ignoreCase = true) }).take(MAX_RECENT)
            if (updated != recent) keyValueService.save(userId, RECENT_KEY, updated)
        }

        suspend fun clearRecentSearches() {
            serverRepository.currentUser?.id?.let { keyValueService.save(it, RECENT_KEY, emptyList<String>()) }
        }

        private fun file(userId: UUID) = File(File(context.cacheDir, "search"), "${userId.toServerString()}_titles.json")

        private fun read(userId: UUID): Titles? =
            try {
                file(userId)
                    .takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < MAX_AGE_MS }
                    ?.let { file ->
                        val names = json.decodeFromString<List<String>>(file.readText())
                        Titles(userId, names.map { KnownTitle(it, true) }, file.lastModified())
                    }
            } catch (ex: Exception) {
                Timber.w(ex, "Error reading saved titles")
                null
            }

        private fun write(
            userId: UUID,
            names: List<String>,
        ) {
            try {
                val file = file(userId)
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString(names))
            } catch (ex: Exception) {
                Timber.w(ex, "Error saving titles")
            }
        }

        private fun DiscoverItem.toKnownTitle() =
            title?.takeIf { it.isNotBlank() }?.let { KnownTitle(it, inLibrary = jellyfinItemId != null) }

        companion object {
            /** The Discover rows saved by [DiscoverCache] with titles people are likely to look for */
            private val POPULAR_ROWS =
                listOf(
                    DiscoverRequestType.TRENDING,
                    DiscoverRequestType.DISCOVER_TV,
                    DiscoverRequestType.DISCOVER_MOVIES,
                    DiscoverRequestType.UPCOMING_MOVIES,
                    DiscoverRequestType.UPCOMING_TV,
                ).map { it.name }
            private const val RECENT_KEY = "recentSearches"
            private const val MAX_RECENT = 8
            private const val MAX_ONLINE = 500
            private val REFRESH_AFTER_MS = 6.hours.inWholeMilliseconds
            private val MAX_AGE_MS = 30.days.inWholeMilliseconds
        }
    }
