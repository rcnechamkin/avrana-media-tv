package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.hilt.DefaultCoroutineScope
import com.github.damontecres.wholphin.ui.SlimItemFields
import com.github.damontecres.wholphin.ui.collectLatestIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val CANDIDATES = 20
private const val RECENT_PICKS = 30

/** The ids are part of the request's address, which servers and proxies limit to about 8 KB */
private const val MAX_EXCLUDED_IDS = 100

/** Titles that were watched since what the user likes was looked up are skipped, but not forever */
private const val TASTE_TRIES = 3

/**
 * Avrana: picks a film or series that the user hasn't watched. It's random, but leans towards what they watch.
 */
@Singleton
class SurpriseService
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val tasteService: TasteService,
        @DefaultCoroutineScope scope: CoroutineScope,
    ) {
        /** The last picks of the signed-in user, newest last */
        private val recent = mutableMapOf<UUID, List<UUID>>()

        /** The user of the last pick, if it was one that they may like, and why */
        @Volatile
        private var lastPick: Pair<UUID, TastePick>? = null

        init {
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(scope) { userId ->
                    synchronized(recent) { recent.keys.retainAll { it == userId } }
                }
        }

        /**
         * Pick something that wasn't picked recently. Recent picks are used again once there is nothing else.
         *
         * @param exclude never pick any of these
         * @return null if there is nothing (else) to pick
         */
        suspend fun pick(
            userId: UUID,
            exclude: Set<UUID>,
        ): BaseItem? {
            lastPick = null
            val recentPicks = synchronized(recent) { recent[userId].orEmpty() }
            val item =
                fetchLiked(userId, exclude + recentPicks)
                    ?: fetch(userId, exclude + recentPicks)
                    ?: if (exclude.containsAll(recentPicks)) {
                        null
                    } else {
                        synchronized(recent) { recent.remove(userId) }
                        fetch(userId, exclude)
                    }
            if (item != null) remember(userId, item.id)
            return item
        }

        /**
         * The name of something they watched that is much like the last pick, if this is the last pick
         */
        fun because(
            userId: UUID,
            itemId: UUID,
        ): String? = lastPick?.takeIf { (user, pick) -> user == userId && pick.id == itemId }?.second?.because

        private suspend fun fetchLiked(
            userId: UUID,
            exclude: Set<UUID>,
        ): BaseItem? {
            var skip = exclude
            repeat(TASTE_TRIES) {
                val pick = tasteService.pick(userId, skip) ?: return null
                val item =
                    api.libraryApi
                        .getItems(GetItemsRequest(userId = userId, ids = listOf(pick.id), fields = SlimItemFields))
                        .content.items
                        .firstOrNull()
                if (item != null && item.userData?.played != true) {
                    lastPick = userId to pick
                    return BaseItem(item)
                }
                skip = skip + pick.id
            }
            return null
        }

        /**
         * Get the item again, for example because it was partly watched since it was picked
         */
        suspend fun refresh(
            userId: UUID,
            item: BaseItem,
        ): BaseItem = BaseItem(api.libraryApi.getItem(itemId = item.id, userId = userId).content)

        private suspend fun fetch(
            userId: UUID,
            exclude: Set<UUID>,
        ): BaseItem? =
            api.libraryApi
                .getItems(
                    GetItemsRequest(
                        userId = userId,
                        recursive = true,
                        includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
                        filters = listOf(ItemFilter.IS_UNPLAYED),
                        collapseBoxSetItems = false,
                        // Otherwise a small library could answer with only items that were already picked
                        excludeItemIds = exclude.toList().takeLast(MAX_EXCLUDED_IDS),
                        sortBy = listOf(ItemSortBy.RANDOM),
                        fields = SlimItemFields,
                        // Enough to include something new, if there is any, besides the excluded ones not sent
                        limit = CANDIDATES + (exclude.size - MAX_EXCLUDED_IDS).coerceAtLeast(0),
                        enableTotalRecordCount = false,
                    ),
                ).content.items
                .firstOrNull { it.id !in exclude }
                ?.let { BaseItem(it) }

        private fun remember(
            userId: UUID,
            itemId: UUID,
        ) = synchronized(recent) {
            // The user may have been switched while waiting for the server
            if (serverRepository.currentUser?.id == userId) {
                recent[userId] = (recent[userId].orEmpty() - itemId + itemId).takeLast(RECENT_PICKS)
            }
        }
    }
