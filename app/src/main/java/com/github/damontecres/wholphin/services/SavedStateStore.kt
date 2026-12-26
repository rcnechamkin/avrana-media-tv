package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.ui.main.settings.Library
import com.github.damontecres.wholphin.ui.toServerString
import com.github.damontecres.wholphin.ui.util.StringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.requestSerializersModule
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class SavedHomeRow(
    /** The row as configured, to find it again among the user's settings */
    val config: HomeRowConfig,
    val title: StringProvider,
    val items: List<BaseItem>,
    val viewOptions: HomeRowViewOptions,
    val rowType: HomeRowConfig?,
    val showViewMore: Boolean,
) {
    fun toState() = HomeRowLoadingState.Success(title, items, viewOptions, rowType, showViewMore)
}

@Serializable
data class SavedHome(
    /** Titles refer to resources, whose IDs are only valid within the same version of the app */
    val appVersion: Int,
    val rows: List<SavedHomeRow>,
)

/**
 * Avrana: what is needed to open the app before, or without, an answer from the server: who the user is, their
 * libraries, and their last home page.
 *
 * Kept outside of the cache directory, because a TV that is low on space clears that without asking.
 */
@Singleton
class SavedStateStore
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val json =
            Json {
                ignoreUnknownKeys = true
                classDiscriminator = "_type"
                serializersModule = requestSerializersModule
            }
        private val mutex = Mutex()

        private fun userDir(userId: UUID) = File(File(context.noBackupFilesDir, "saved_state"), userId.toServerString())

        suspend fun getUserConfig(userId: UUID): ServerUserConfig? =
            read(userId, USER, ServerUserConfig.serializer())?.takeIf { it.id == userId }

        suspend fun saveUserConfig(config: ServerUserConfig) = write(config.id, USER, ServerUserConfig.serializer(), config)

        suspend fun getLibraries(userId: UUID): List<Library>? = read(userId, LIBRARIES, ListSerializer(Library.serializer()))

        suspend fun saveLibraries(
            userId: UUID,
            libraries: List<Library>,
        ) = write(userId, LIBRARIES, ListSerializer(Library.serializer()), libraries)

        suspend fun getHome(userId: UUID): SavedHome? =
            read(userId, HOME, SavedHome.serializer())?.takeIf { it.appVersion == BuildConfig.VERSION_CODE }

        /** @param rows the configured rows with what they show. Rows that failed to load are left out. */
        suspend fun saveHome(
            userId: UUID,
            rows: List<Pair<HomeRowConfig, HomeRowLoadingState>>,
        ) {
            val saved =
                rows.mapNotNull { (config, state) ->
                    (state as? HomeRowLoadingState.Success)?.let {
                        SavedHomeRow(
                            config = config,
                            title = it.title,
                            items = it.items.filterNotNull().take(ITEMS_PER_ROW).map(::slim),
                            viewOptions = it.viewOptions,
                            rowType = it.rowType,
                            showViewMore = it.showViewMore,
                        )
                    }
                }
            write(userId, HOME, SavedHome.serializer(), SavedHome(BuildConfig.VERSION_CODE, saved))
        }

        suspend fun remove(userId: UUID) =
            withContext(WholphinDispatchers.IO) {
                mutex.withLock { userDir(userId).deleteRecursively() }
            }

        /** Leaves out the bulky details that the home page doesn't show */
        private fun slim(item: BaseItem) =
            item.copy(
                data =
                    item.data.copy(
                        mediaSources = null,
                        mediaStreams = null,
                        people = null,
                        chapters = null,
                        trickplay = null,
                    ),
            )

        private suspend fun <T> read(
            userId: UUID,
            name: String,
            serializer: KSerializer<T>,
        ): T? =
            withContext(WholphinDispatchers.IO) {
                try {
                    val text = mutex.withLock { File(userDir(userId), name).takeIf { it.exists() }?.readText() }
                    text?.let { json.decodeFromString(serializer, it) }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Error reading saved %s", name)
                    null
                }
            }

        private suspend fun <T> write(
            userId: UUID,
            name: String,
            serializer: KSerializer<T>,
            data: T,
        ) = withContext(WholphinDispatchers.IO) {
            try {
                val text = json.encodeToString(serializer, data)
                mutex.withLock {
                    val file = File(userDir(userId), name)
                    file.parentFile?.mkdirs()
                    // The TV can lose power at any time, so never leave a half-written file behind
                    val temp = File(file.parentFile, "$name.tmp")
                    temp.writeText(text)
                    if (!temp.renameTo(file)) {
                        file.delete()
                        temp.renameTo(file)
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Error saving %s", name)
            }
        }

        companion object {
            private const val USER = "user.json"
            private const val LIBRARIES = "libraries.json"
            private const val HOME = "home.json"

            /** More than fit on the screen; the rest arrives with the server's answer */
            const val ITEMS_PER_ROW = 15
        }
    }
