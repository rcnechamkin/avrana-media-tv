package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.RequestApi
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.ui.HomeItemFields
import com.github.damontecres.wholphin.ui.SlimItemFields
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetSimilarItemsRequest
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber

/**
 * Avrana Media home rails, built from Jellyfin and Seerr:
 * - Requested by you, now available (Seerr requests that are in the library and unwatched)
 * - Because you watched (Jellyfin similar items for the last thing you finished)
 * - New for you (Next Up episodes that arrived recently, plus new films from collections you've started)
 */
@Singleton
class AvranaRailsService
    @Inject
    constructor(
        private val api: ApiClient,
        private val seerrService: SeerrService,
        private val seerrServerRepository: SeerrServerRepository,
        private val latestNextUpService: LatestNextUpService,
        private val serverRepository: ServerRepository,
    ) {
        private val fields = HomeItemFields + listOf(ItemFields.DATE_CREATED)

        /** The films in each collection, so that every visit to the home page doesn't ask for dozens of collections */
        private val collectionFilms = ConcurrentHashMap<Triple<UUID, UUID, Int?>, List<UUID>>()

        /** Unwatched library items from the member's own Seerr requests that are now available. Empty without Seerr. */
        suspend fun requestedAvailable(
            userId: UUID,
            limit: Int,
        ): List<BaseItem> {
            // The Seerr sign-in runs at app start alongside the home page; give it a moment.
            // It only begins after the plugin check, so a slow check must not use up that time.
            val connection = seerrServerRepository.connection
            if (!connection.value.signInSettled) serverRepository.awaitServerPluginInstalled()
            if (!awaitSeerrSignIn(connection, 10_000)) return emptyList()
            val seerrUserId =
                withTimeoutOrNull(5_000) { seerrServerRepository.currentUserId.filterNotNull().first() }
                    ?: return emptyList()
            val requests =
                seerrService.api.requestApi
                    .requestGet(
                        take = 60,
                        filter = RequestApi.FilterRequestGet.AVAILABLE,
                        sort = RequestApi.SortRequestGet.MODIFIED,
                        requestedBy = seerrUserId,
                    ).results
                    .orEmpty()
            val ids =
                requests
                    .mapNotNull { it.media?.jellyfinMediaId?.toUUIDOrNull() }
                    .distinct()
            if (ids.isEmpty()) return emptyList()
            val byId =
                api.libraryApi
                    .getItems(userId = userId, ids = ids, fields = fields, enableUserData = true)
                    .content.items
                    .associateBy { it.id }
            // Keep Seerr's order (most recently made available first).
            return ids
                .mapNotNull { byId[it] }
                .filter { it.userData?.played != true }
                .take(limit)
                .map { BaseItem(it, true) }
        }

        /** The last film or show the member finished, and unwatched library items similar to it. */
        suspend fun becauseYouWatched(
            userId: UUID,
            limit: Int,
        ): Pair<String, List<BaseItem>>? {
            val last =
                api.libraryApi
                    .getItems(
                        userId = userId,
                        recursive = true,
                        includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.EPISODE),
                        filters = listOf(ItemFilter.IS_PLAYED),
                        sortBy = listOf(ItemSortBy.DATE_PLAYED),
                        sortOrder = listOf(SortOrder.DESCENDING),
                        limit = 1,
                    ).content.items
                    .firstOrNull() ?: return null
            val (seedId, seedName) =
                if (last.type == BaseItemKind.EPISODE) {
                    (last.seriesId ?: return null) to (last.seriesName ?: return null)
                } else {
                    last.id to (last.name ?: return null)
                }
            val similar =
                api.libraryApi
                    .getSimilarItems(
                        GetSimilarItemsRequest(itemId = seedId, userId = userId, limit = limit * 2, fields = fields),
                    ).content.items
                    .filter { it.userData?.played != true }
                    .take(limit)
                    .map { BaseItem(it, true) }
            return seedName to similar
        }

        /**
         * Next Up episodes that arrived in the last [days] days, then unwatched films added in that window that belong to a
         * collection the member has watched part of. Newest first.
         */
        suspend fun newForYou(
            userId: UUID,
            limit: Int,
            days: Long = 30,
        ): List<BaseItem> =
            coroutineScope {
                val since = LocalDateTime.now().minusDays(days)
                val episodes =
                    async {
                        latestNextUpService
                            .getNextUp(
                                userId = userId,
                                limit = 50,
                                enableRewatching = false,
                                enableResumable = false,
                                maxDays = 0,
                                useSeriesForPrimary = false,
                                // The server leaves out the date unless asked, and without it nothing counts as new
                                fields = SlimItemFields + ItemFields.DATE_CREATED,
                            ).filter { (it.data.dateCreated ?: LocalDateTime.MIN) >= since }
                    }
                val films = async { newFilmsFromStartedCollections(userId, since) }
                (episodes.await().map { it.data } + films.await())
                    .sortedByDescending { it.dateCreated ?: LocalDateTime.MIN }
                    .take(limit)
                    .map { BaseItem(it, false) }
            }

        private suspend fun newFilmsFromStartedCollections(
            userId: UUID,
            since: LocalDateTime,
        ): List<BaseItemDto> =
            try {
                coroutineScope { collectionFilms(userId, since) }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "New for You: collection films failed")
                emptyList()
            }

        private suspend fun kotlinx.coroutines.CoroutineScope.collectionFilms(
            userId: UUID,
            since: LocalDateTime,
        ): List<BaseItemDto> {
            val recent =
                api.libraryApi
                    .getItems(
                        userId = userId,
                        recursive = true,
                        includeItemTypes = listOf(BaseItemKind.MOVIE),
                        filters = listOf(ItemFilter.IS_UNPLAYED),
                        sortBy = listOf(ItemSortBy.DATE_CREATED),
                        sortOrder = listOf(SortOrder.DESCENDING),
                        limit = 60,
                        fields = fields,
                    ).content.items
                    .filter { (it.dateCreated ?: LocalDateTime.MIN) >= since }
                    .associateBy { it.id }
            val result =
                if (recent.isEmpty()) {
                    emptyList()
                } else {
                    val started =
                        api.libraryApi
                            .getItems(
                                userId = userId,
                                recursive = true,
                                includeItemTypes = listOf(BaseItemKind.BOX_SET),
                                fields = listOf(ItemFields.RECURSIVE_ITEM_COUNT),
                                enableUserData = true,
                            ).content.items
                            .filter { box ->
                                val total = box.recursiveItemCount ?: 0
                                val unplayed = box.userData?.unplayedItemCount ?: total
                                total > 0 && unplayed < total
                            }.take(80)
                    val semaphore = Semaphore(6)
                    started
                        .map { box ->
                            async {
                                // A different number of items means that the collection has changed
                                val key = Triple(userId, box.id, box.recursiveItemCount)
                                val films =
                                    collectionFilms[key]
                                        ?: semaphore.withPermit {
                                            api.libraryApi
                                                .getItems(
                                                    userId = userId,
                                                    parentId = box.id,
                                                    includeItemTypes = listOf(BaseItemKind.MOVIE),
                                                    enableUserData = false,
                                                ).content.items
                                                .map { it.id }
                                                .also { collectionFilms[key] = it }
                                        }
                                films.mapNotNull { recent[it] }
                            }
                        }.awaitAll()
                        .flatten()
                        .distinctBy { it.id }
                }
            return result
        }
    }
