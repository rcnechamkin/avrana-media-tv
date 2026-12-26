package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.model.MediaInfo
import com.github.damontecres.wholphin.api.seerr.model.MediaRequest
import com.github.damontecres.wholphin.api.seerr.model.UserUserIdRequestsGet200Response
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.ui.successQueryResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AvranaRailsServiceTest {
    private val film = movie()
    private val connection = MutableStateFlow(SeerrState(signInPending = true))
    private val pluginInstalled = MutableStateFlow<Boolean?>(null)
    private val seerrServerRepository =
        mockk<SeerrServerRepository> {
            every { connection } returns this@AvranaRailsServiceTest.connection
            every { currentUserId } returns MutableStateFlow(1)
        }
    private val serverRepository =
        mockk<ServerRepository> {
            coEvery { awaitServerPluginInstalled() } coAnswers { pluginInstalled.filterNotNull().first() }
        }
    private val seerrService =
        mockk<SeerrService> {
            coEvery { api.requestApi.requestGet(any(), any(), any(), any(), any(), any(), any()) } returns
                UserUserIdRequestsGet200Response(
                    results =
                        listOf(
                            mockk<MediaRequest> {
                                every { media } returns MediaInfo(jellyfinMediaId = film.id.toString())
                            },
                        ),
                )
        }
    private val api =
        mockk<ApiClient> {
            coEvery {
                libraryApi.getItems(userId = any(), ids = any(), fields = any(), enableUserData = any())
            } returns successQueryResult(listOf(film))
        }
    private val service =
        AvranaRailsService(api, seerrService, seerrServerRepository, mockk(), serverRepository)

    private suspend fun requested() = service.requestedAvailable(UUID.randomUUID(), 10).map { it.id }

    @Test
    fun `A slow plugin check doesn't count against the Seerr sign-in`() =
        runTest {
            launch {
                delay(7_000)
                pluginInstalled.value = false
                delay(4_000)
                connection.value = SeerrState(SeerrConnectionStatus.Success(mockk()))
            }
            assertEquals(listOf(film.id), requested())
            assertEquals(11_000, currentTime)
        }

    @Test
    fun `Without a sign-in nothing waits for the plugin check`() =
        runTest {
            connection.value = SeerrState()
            assertEquals(emptyList<UUID>(), requested())
            assertEquals(0, currentTime)
        }
}
