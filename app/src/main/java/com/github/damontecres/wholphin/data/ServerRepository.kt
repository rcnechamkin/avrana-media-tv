package com.github.damontecres.wholphin.data

import android.content.Context
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.services.SavedStateStore
import com.github.damontecres.wholphin.services.hilt.IoDispatcher
import com.github.damontecres.wholphin.util.ServerConnection
import com.github.damontecres.wholphin.util.StepTimer
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.isServerUnreachable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.authenticationApi
import org.jellyfin.sdk.api.client.extensions.systemApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.AuthenticationResult
import org.jellyfin.sdk.model.api.UserDto
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles managing the current server & user as well as adding & removing new ones
 */
@Singleton
class ServerRepository
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        val jellyfin: Jellyfin,
        val serverDao: JellyfinServerDao,
        val apiClient: ApiClient,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        private val mostRecentServerProvider: MostRecentServerProvider,
        private val savedStateStore: SavedStateStore,
    ) {
        private var _current = MutableStateFlow<CurrentUser?>(null)
        val current: StateFlow<CurrentUser?> = _current

        private var _currentUserDto = MutableStateFlow<ServerUserConfig?>(null)
        val currentUserDto: ServerUserConfig? get() = _currentUserDto.value
        val currentUserDtoFlow: StateFlow<ServerUserConfig?> get() = _currentUserDto

        val currentServer: JellyfinServer? get() = _current.value?.server
        val currentServerFlow: Flow<JellyfinServer?> get() = _current.map { it?.server }
        val currentUser: JellyfinUser? get() = _current.value?.user

        @OptIn(ExperimentalCoroutinesApi::class)
        val currentUserFlow: Flow<JellyfinUser?>
            get() =
                _current
                    .flatMapLatest { user ->
                        if (user?.user != null) {
                            serverDao
                                .getUserFlow(user.user.serverId, user.user.id)
                                .distinctUntilChanged()
                        } else {
                            flow { emit(null) }
                        }
                    }

        /** Whether the server has the companion plugin, or null while that isn't known yet */
        val serverPluginInstalled = MutableStateFlow<Boolean?>(null)

        /** Avrana: whether the server has the companion plugin, waiting for its answer if necessary */
        suspend fun awaitServerPluginInstalled(): Boolean = serverPluginInstalled.filterNotNull().first()

        private val _connection = MutableStateFlow(ServerConnection.CONNECTED)

        /** Avrana: whether the server can be reached. While it can't, [checkSession] should be called now and then. */
        val connection: StateFlow<ServerConnection> = _connection

        private val _reconnects = MutableStateFlow(0)

        /** Avrana: goes up each time the server can be reached again, when anything that failed meanwhile should be redone */
        val reconnects: StateFlow<Int> = _reconnects

        /**
         * Adds a server to the app database and updated the [ApiClient] to the server's URL
         *
         * The current user is removed
         */
        suspend fun addAndChangeServer(server: JellyfinServer) {
            withContext(ioDispatcher) {
                serverDao.addOrUpdateServer(server)
            }
            apiClient.update(baseUrl = server.url, accessToken = null)
            _current.value = null
            _connection.value = ServerConnection.CONNECTED
            mostRecentServerProvider.clearUser()
        }

        /**
         * Saves the server & user to the app database and updates the [ApiClient] to use this server & user
         */
        suspend fun changeUser(
            server: JellyfinServer,
            user: JellyfinUser,
        ): CurrentUser =
            withContext(ioDispatcher) {
                if (server.id != user.serverId) {
                    throw IllegalStateException("User is not part of the server")
                }
                Timber.v("Changing user to ${user.name} on ${server.url}")
                apiClient.update(baseUrl = server.url, accessToken = user.accessToken)
                val userDto =
                    try {
                        apiClient.userApi.getCurrentUser().content
                    } catch (ex: Exception) {
                        // Someone who has signed in here before can still open the app while the server is down
                        if (!ex.isServerUnreachable || user.accessToken.isNullOrBlank() || user.rowId <= 0) {
                            // Whoever is still signed in must not go on with this user's token
                            _current.value?.let { apiClient.update(baseUrl = it.server.url, accessToken = it.user.accessToken) }
                            throw ex
                        }
                        Timber.w(ex, "Server can't be reached, using the saved user")
                        val config =
                            savedStateStore.getUserConfig(user.id)
                                ?: ServerUserConfig(id = user.id, name = user.name, serverId = server.id)
                        return@withContext useSaved(server, serverDao.addOrUpdateUser(user), config, ServerConnection.OFFLINE)
                    }
                val updatedServer =
                    try {
                        val sysInfo by apiClient.systemApi.getPublicSystemInfo()
                        server.copy(name = sysInfo.serverName, version = sysInfo.version)
                    } catch (ex: Exception) {
                        Timber.w(ex, "Exception fetching public system info")
                        server
                    }
                var updatedUser =
                    user.copy(
                        id = userDto.id,
                        name = userDto.name,
                    )
                serverDao.addOrUpdateServer(updatedServer)
                updatedUser = serverDao.addOrUpdateUser(updatedUser)

                val currentUser = CurrentUser(updatedServer, updatedUser)
                mostRecentServerProvider.save(currentUser)
                _current.value = currentUser
                setUserConfig(ServerUserConfig(userDto))
                setConnected()
                return@withContext currentUser
            }

        /** Avrana: sign in with what is saved on the device, without waiting for the server */
        private suspend fun useSaved(
            server: JellyfinServer,
            user: JellyfinUser,
            config: ServerUserConfig,
            connection: ServerConnection,
        ): CurrentUser {
            val currentUser = CurrentUser(server, user)
            apiClient.update(baseUrl = server.url, accessToken = user.accessToken)
            mostRecentServerProvider.save(currentUser)
            _connection.value = connection
            _current.value = currentUser
            _currentUserDto.value = config
            return currentUser
        }

        private suspend fun setUserConfig(config: ServerUserConfig) {
            _currentUserDto.value = config
            savedStateStore.saveUserConfig(config)
        }

        /**
         * Avrana: ask the server about the current user, after signing in from what is saved or losing the connection
         *
         * @return the server to sign in to again if it no longer accepts the user, otherwise null
         */
        suspend fun checkSession(): JellyfinServer? =
            withContext(ioDispatcher) {
                val checked = _current.value ?: return@withContext null
                // Another user is being signed in, and the answer would be about them
                if (!isCurrent(checked)) return@withContext null
                try {
                    val userDto = apiClient.userApi.getCurrentUser().content
                    // The user may have been switched while waiting
                    if (!isCurrent(checked) || userDto.id != checked.user.id) return@withContext null
                    setUserConfig(ServerUserConfig(userDto))
                    setConnected()
                    updateServerInfo(checked)
                    null
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Error checking session")
                    if (!isCurrent(checked)) return@withContext null
                    val refused = ex is InvalidStatusException && (ex.status == 401 || ex.status == 403)
                    if (refused && _connection.value != ServerConnection.CONNECTED) {
                        _connection.value = ServerConnection.CONNECTED
                        _current.value = null
                        _currentUserDto.value = null
                        mostRecentServerProvider.clearUser()
                        checked.server
                    } else {
                        if (!refused) _connection.value = ServerConnection.OFFLINE
                        null
                    }
                }
            }

        private fun setConnected() {
            val wasOffline = _connection.value == ServerConnection.OFFLINE
            _connection.value = ServerConnection.CONNECTED
            if (wasOffline) _reconnects.update { it + 1 }
        }

        /** Whether this is still the user, and also the one that requests are made for */
        private fun isCurrent(user: CurrentUser) =
            apiClient.accessToken == user.user.accessToken &&
                _current.value?.let {
                    it.server.id == user.server.id && it.user.id == user.user.id && it.user.accessToken == user.user.accessToken
                } == true

        /** The server may have been updated since it was saved */
        private suspend fun updateServerInfo(checked: CurrentUser) {
            try {
                val sysInfo = apiClient.systemApi.getPublicSystemInfo().content
                val server = checked.server.copy(name = sysInfo.serverName, version = sysInfo.version)
                if (server != checked.server && isCurrent(checked)) {
                    serverDao.addOrUpdateServer(server)
                    _current.update { if (it?.server?.id == server.id) it.copy(server = server) else it }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Exception fetching public system info")
            }
        }

        private val checkRequests = Channel<Unit>(Channel.CONFLATED)

        /** Avrana: look for the server now, instead of after the current wait */
        fun requestCheck() {
            checkRequests.trySend(Unit)
        }

        /** Waits for [requestCheck], but no longer than [timeout] */
        suspend fun awaitCheckRequest(timeout: Duration) {
            withTimeoutOrNull(timeout) { checkRequests.receive() }
        }

        /** Avrana: call when a request failed, to start checking for the server if it couldn't be reached */
        fun reportFailure(ex: Throwable) {
            if (ex.isServerUnreachable && _current.value != null) _connection.value = ServerConnection.OFFLINE
        }

        /**
         * Try to restore the most recent session
         *
         * Does not check if auto sign-in is enabled, but does check if the user profile is protected
         */
        suspend fun restoreLastSession(): RestoredSession {
            val timer = StepTimer()
            val recentServer = mostRecentServerProvider.get()
            Timber.d("restoreLastSession: recentServer=%s", recentServer)
            val result =
                when (recentServer) {
                    MostRecentServer.None -> {
                        RestoredSession.None
                    }

                    is MostRecentServer.Server -> {
                        val server = serverDao.getServer(recentServer.serverId)
                        if (server != null) {
                            RestoredSession.ServerOnly(server.server)
                        } else {
                            RestoredSession.None
                        }
                    }

                    is MostRecentServer.ServerAndUser -> {
                        val currentUser =
                            tryRestoreSaved(recentServer.serverId, recentServer.userId)
                                ?: try {
                                    tryChangeUser(recentServer.serverId, recentServer.userId)
                                } catch (ex: InvalidStatusException) {
                                    if (ex.status != 401 && ex.status != 403) throw ex
                                    Timber.w(ex, "User has to sign in again")
                                    null
                                }
                        if (currentUser != null) {
                            if (currentUser.user.isProtected) {
                                RestoredSession.ServerOnly(currentUser.server)
                            } else {
                                RestoredSession.Success(currentUser)
                            }
                        } else {
                            getMostRecentServerInternal(recentServer)
                        }
                    }
                }
            timer.step("restore")
            Timber.i("Session timing: %s", timer)
            return result
        }

        /**
         * Avrana: opens the app without waiting for the server if the user has been signed in on this device before.
         * The server is asked by [checkSession] afterwards.
         */
        private suspend fun tryRestoreSaved(
            serverId: UUID,
            userId: UUID,
        ): CurrentUser? =
            withContext(ioDispatcher) {
                val server = serverDao.getServer(serverId) ?: return@withContext null
                val user = server.users.firstOrNull { it.id == userId } ?: return@withContext null
                if (user.isProtected || user.accessToken.isNullOrBlank()) return@withContext null
                val config = savedStateStore.getUserConfig(userId) ?: return@withContext null
                useSaved(server.server, user, config, ServerConnection.UNCONFIRMED)
            }

        /**
         * Get the most recently used server, if any
         */
        suspend fun getMostRecentServer(): RestoredSession = getMostRecentServerInternal(mostRecentServerProvider.get())

        suspend fun getMostRecentServerInternal(recentServer: MostRecentServer): RestoredSession {
            val recentServer = recentServer ?: mostRecentServerProvider.get()
            val serverId =
                when (recentServer) {
                    MostRecentServer.None -> null
                    is MostRecentServer.Server -> recentServer.serverId
                    is MostRecentServer.ServerAndUser -> recentServer.serverId
                }
            val server = serverId?.let { serverDao.getServer(serverId)?.server }
            return if (server != null) {
                RestoredSession.ServerOnly(server)
            } else {
                RestoredSession.None
            }
        }

        /**
         * Try to change to the given server & user. If the user's profile is protected, returns null
         *
         * @return the server/user or null if the session could not be restored
         */
        suspend fun tryChangeUser(
            serverId: UUID?,
            userId: UUID?,
        ): CurrentUser? =
            withContext(ioDispatcher) {
                return@withContext if (serverId == null || userId == null) {
                    _current.value = null
                    null
                } else {
                    val serverAndUsers = serverDao.getServer(serverId)
                    if (serverAndUsers != null) {
                        val user = serverAndUsers.users.firstOrNull { it.id == userId }
                        if (user != null && !user.isProtected) {
                            changeUser(serverAndUsers.server, user)
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
            }

        /**
         * Given a successful [AuthenticationResult], switch to the user that just authenticated
         */
        suspend fun changeUser(
            serverUrl: String,
            authenticationResult: AuthenticationResult,
            existingUser: JellyfinUser?,
        ) = withContext(ioDispatcher) {
            val accessToken = authenticationResult.accessToken
            if (accessToken != null) {
                val authedUser = authenticationResult.user
                val server =
                    authenticationResult.serverId?.toUUIDOrNull()?.let {
                        JellyfinServer(
                            id = it,
                            name = authedUser?.serverName,
                            url = serverUrl,
                            null,
                        )
                    }
                if (server != null) {
                    val user =
                        authedUser?.let {
                            if (existingUser != null) {
                                Timber.d("Re-using existing user")
                                existingUser.copy(
                                    // If the server authenticated via the server, always remove the PIN
                                    pin = null,
                                    accessToken = accessToken,
                                    lastUsed = ZonedDateTime.now(),
                                )
                            } else {
                                Timber.d("Creating new user")
                                JellyfinUser(
                                    id = it.id,
                                    name = it.name,
                                    serverId = server.id,
                                    accessToken = accessToken,
                                    lastUsed = ZonedDateTime.now(),
                                )
                            }
                        }
                    if (user != null) {
                        return@withContext changeUser(server, user)
                    } else {
                        throw IllegalArgumentException("Authentication result's user was null")
                    }
                } else {
                    throw IllegalArgumentException("Authentication result's serverId not valid: ${authenticationResult.serverId}")
                }
            } else {
                throw IllegalArgumentException("Authentication result's access token was null")
            }
        }

        suspend fun removeUser(user: JellyfinUser) {
            if (current.value?.user?.id == user.id) {
                withContext(WholphinDispatchers.Main) {
                    _current.value = null
                    _connection.value = ServerConnection.CONNECTED
                }
                mostRecentServerProvider.clearUser()
                apiClient.update(accessToken = null)
            }
            withContext(ioDispatcher) {
                serverDao.deleteUser(user.serverId, user.id)
                savedStateStore.remove(user.id)
            }
        }

        suspend fun removeServer(server: JellyfinServer) {
            if (current.value?.server?.id == server.id) {
                withContext(WholphinDispatchers.Main) {
                    _current.value = null
                    _connection.value = ServerConnection.CONNECTED
                }
                mostRecentServerProvider.clear()
                apiClient.update(baseUrl = null, accessToken = null)
            }
            withContext(ioDispatcher) {
                val users = serverDao.getServer(server.id)?.users.orEmpty()
                serverDao.deleteServer(server.id)
                users.forEach { savedStateStore.remove(it.id) }
            }
        }

        suspend fun switchServerOrUser() {
            mostRecentServerProvider.clear()
        }

        suspend fun updateUserAuth(
            user: JellyfinUser,
            pin: String?,
            requireLogin: Boolean,
        ) {
            val newUser = user.copy(pin = pin, requireLogin = requireLogin)
            val updatedUser = serverDao.addOrUpdateUser(newUser)
            val cur = current.value
            if (cur?.user?.id == updatedUser.id && cur.server?.id == user.serverId) {
                // Updating current user, so push out the change
                current.value?.let {
                    val newCurrent = it.copy(user = updatedUser)
                    _current.value = newCurrent
                }
            }
        }

        suspend fun authorizeQuickConnect(code: String): Boolean =
            withContext(ioDispatcher) {
                val userId = current.value?.user?.id
                if (userId == null) {
                    Timber.e("No user logged in for Quick Connect authorization")
                    throw IllegalStateException("Must be logged in to authorize Quick Connect")
                }
                val response = apiClient.authenticationApi.authorizeQuickConnect(code, userId)
                response.content
            }

        /**
         * Update [currentUserDto] by querying the server
         */
        suspend fun updateUserDto() {
            val userDto by apiClient.userApi.getCurrentUser()
            updateUserDto(userDto)
        }

        /**
         * Update [currentUserDto] with the specified [UserDto]
         *
         * This will only update if the [UserDto] is for the [currentUser]
         */
        fun updateUserDto(userDto: UserDto) {
            _currentUserDto.update {
                if (currentUser?.id == userDto.id) ServerUserConfig(userDto) else it
            }
        }
    }

@Serializable
data class CurrentUser(
    val server: JellyfinServer,
    val user: JellyfinUser,
)
