package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.ui.toServerString
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.days

@Serializable
data class CachedDiscoverGenre(
    val id: Int,
    val name: String,
    val imageUrl: String?,
)

/**
 * One row of the Discover page, or the Requests page. Only one of the lists is used, depending on the row.
 *
 * @param requestIds for the Requests page, the request that each of the [items] belongs to
 */
@Serializable
data class CachedDiscoverRow(
    val items: List<DiscoverItem> = emptyList(),
    val genres: List<CachedDiscoverGenre> = emptyList(),
    val requestIds: List<Int> = emptyList(),
)

/**
 * Avrana: remembers the last Discover rows per user, so the page opens with them at once and is updated when
 * the server answers. Lives in the cache directory: losing it only means loading from the server again.
 */
@Singleton
class DiscoverCache
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val json = Json { ignoreUnknownKeys = true }
        private val mutex = Mutex()

        private fun file(
            userId: UUID,
            row: String,
        ) = File(File(context.cacheDir, "discover"), "${userId.toServerString()}_$row.json")

        suspend fun get(
            userId: UUID,
            row: String,
        ): CachedDiscoverRow? =
            withContext(WholphinDispatchers.IO) {
                mutex.withLock {
                    try {
                        file(userId, row)
                            .takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < MAX_AGE_MS }
                            ?.let { json.decodeFromString<CachedDiscoverRow>(it.readText()) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error reading cached Discover row %s", row)
                        null
                    }
                }
            }

        suspend fun put(
            userId: UUID,
            row: String,
            data: CachedDiscoverRow,
        ) = withContext(WholphinDispatchers.IO) {
            mutex.withLock {
                try {
                    val file = file(userId, row)
                    file.parentFile?.mkdirs()
                    file.writeText(json.encodeToString(data))
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Error caching Discover row %s", row)
                }
            }
        }

        companion object {
            private val MAX_AGE_MS = 7.days.inWholeMilliseconds
        }
    }
