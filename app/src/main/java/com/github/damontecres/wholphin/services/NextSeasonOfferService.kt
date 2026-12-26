package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.model.TvDetails
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.canRequestTv
import com.github.damontecres.wholphin.services.hilt.DefaultCoroutineScope
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchDefault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private val TIMEOUT = 5.seconds

/** A season as Seerr knows it */
data class SeerrSeason(
    val number: Int,
    val availability: SeerrAvailability = SeerrAvailability.UNKNOWN,
    val requested: Boolean = false,
)

/**
 * The season to offer after the last episode of a season, or null for none
 *
 * @param librarySeasons the numbers of the seasons in the library
 */
fun nextSeasonOffer(
    finishedSeason: Int,
    librarySeasons: Collection<Int>,
    seerrSeasons: List<SeerrSeason>,
): Int? =
    if (finishedSeason <= 0 || finishedSeason != librarySeasons.maxOrNull()) {
        null
    } else {
        seerrSeasons
            .filter { it.number > finishedSeason && !it.requested }
            // A partly available season is in the library already, and a blocklisted one can't be requested
            .filter { it.availability == SeerrAvailability.UNKNOWN || it.availability == SeerrAvailability.DELETED }
            .minOfOrNull { it.number }
    }

/**
 * The seasons that can be requested, with what is known about them, including requests in 4K
 */
fun TvDetails.seerrSeasons(): List<SeerrSeason> {
    val requested =
        mediaInfo
            ?.requests
            .orEmpty()
            .flatMap { it.seasons.orEmpty() }
            .mapNotNull { it.seasonNumber }
            .toSet()
    val inMediaInfo = mediaInfo?.seasons.orEmpty()
    return seasons
        .orEmpty()
        // Announced, but there is nothing to request yet
        .filter { it.episodeCount != 0 }
        .mapNotNull { season ->
            val number = season.seasonNumber ?: return@mapNotNull null
            val statuses =
                (inMediaInfo.filter { it.seasonNumber == number } + season)
                    .flatMap { listOf(it.status, it.status4k) }
                    .mapNotNull { SeerrAvailability.from(it) }
            SeerrSeason(
                number = number,
                availability =
                    statuses.firstOrNull { it != SeerrAvailability.UNKNOWN && it != SeerrAvailability.DELETED }
                        ?: SeerrAvailability.UNKNOWN,
                requested = number in requested,
            )
        }
}

/**
 * @param series as found in Seerr, where the season can be requested
 */
data class NextSeasonOffer(
    val userId: UUID,
    val series: DiscoverItem,
    val season: Int,
)

/**
 * Avrana: after the last episode in the library, offers to request the next season if Seerr knows one
 *
 * This outlives the playback page, which closes without waiting for the lookup.
 */
@Singleton
class NextSeasonOfferService
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val seerrServerRepository: SeerrServerRepository,
        private val seerrService: SeerrService,
        @param:DefaultCoroutineScope private val scope: CoroutineScope,
    ) {
        private val _offer = MutableStateFlow<NextSeasonOffer?>(null)
        val offer: StateFlow<NextSeasonOffer?> = _offer

        private var job: Job? = null

        /** User, series in Seerr and season of the offers that were declined since the app started */
        private val declined = mutableSetOf<Triple<UUID, Int, Int>>()

        init {
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(scope) { userId ->
                    synchronized(this) {
                        if (_offer.value?.userId != userId) {
                            _offer.value = null
                        }
                    }
                }
        }

        /**
         * Look for a season to offer without holding up the caller. Any failure means that there is no offer.
         */
        fun onEpisodeFinished(item: BaseItem) {
            val userId = serverRepository.currentUser?.id ?: return
            synchronized(this) {
                job?.cancel()
                _offer.value = null
                job =
                    scope.launchDefault {
                        val offer =
                            try {
                                withTimeoutOrNull(TIMEOUT) { findOffer(userId, item.data) }
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                Timber.w(ex, "Error looking for the next season")
                                null
                            }
                        if (offer != null) publish(offer)
                    }
            }
        }

        /** The user doesn't want the season, so don't offer it again */
        fun decline(offer: NextSeasonOffer) =
            synchronized(this) {
                declined += offer.key
                clear(offer)
            }

        fun clear(offer: NextSeasonOffer) {
            _offer.compareAndSet(offer, null)
        }

        private fun publish(offer: NextSeasonOffer) =
            synchronized(this) {
                // The user may have been switched while waiting for the servers
                if (serverRepository.currentUser?.id == offer.userId && offer.key !in declined) {
                    _offer.value = offer
                }
            }

        private suspend fun findOffer(
            userId: UUID,
            episode: BaseItemDto,
        ): NextSeasonOffer? {
            val seriesId = episode.seriesId ?: return null
            val finishedSeason = episode.parentIndexNumber ?: return null
            if (episode.type != BaseItemKind.EPISODE || finishedSeason <= 0) return null
            val seerr = seerrServerRepository.current.first()
            if (!seerr?.config.canRequestTv) return null

            // Nothing left to play doesn't mean that this was the last episode, so ask for what the library has
            val seasons =
                api.showApi
                    .getSeasons(seriesId = seriesId, userId = userId, isMissing = false)
                    .content.items
                    .filter { (it.indexNumber ?: 0) > 0 }
            val lastSeason = seasons.maxByOrNull { it.indexNumber!! } ?: return null
            if (lastSeason.indexNumber != finishedSeason) return null
            val episodes =
                api.showApi
                    .getEpisodes(seriesId = seriesId, userId = userId, seasonId = lastSeason.id, isMissing = false)
                    .content.items
            if (!isLastEpisode(episode, episodes)) return null

            val series = BaseItem(api.libraryApi.getItem(itemId = seriesId, userId = userId).content)
            val tv = seerrService.getTvSeries(series) ?: return null
            val season =
                nextSeasonOffer(finishedSeason, seasons.mapNotNull { it.indexNumber }, tv.seerrSeasons())
                    ?: return null
            return NextSeasonOffer(userId, seerrService.createDiscoverItem(tv), season)
        }
    }

private val NextSeasonOffer.key get() = Triple(userId, series.id, season)

private fun isLastEpisode(
    episode: BaseItemDto,
    seasonEpisodes: List<BaseItemDto>,
): Boolean {
    // Specials that aired during the season are listed with it
    val regular = seasonEpisodes.filter { it.parentIndexNumber == episode.parentIndexNumber }
    val number = regular.firstOrNull { it.id == episode.id }?.indexNumber ?: return false
    return regular.all { it.indexNumber != null && it.indexNumber!! <= number }
}
