package com.github.damontecres.wholphin.services

import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeerrSignInTest {
    private val success = SeerrConnectionStatus.Success(mockk())
    private val error = SeerrConnectionStatus.Error(mockk(), mockk(), Exception())

    @Test
    fun `No waiting without a sign-in`() =
        runTest {
            Assert.assertFalse(awaitSeerrSignIn(MutableStateFlow(SeerrState()), 10_000))
            Assert.assertFalse(awaitSeerrSignIn(MutableStateFlow(SeerrState(error)), 10_000))
            Assert.assertTrue(awaitSeerrSignIn(MutableStateFlow(SeerrState(success)), 10_000))
            Assert.assertEquals(0, currentTime)
        }

    @Test
    fun `Waits for a running sign-in`() =
        runTest {
            val state = MutableStateFlow(SeerrState(signInPending = true))
            launch {
                delay(1_000)
                // The server plugin's Seerr failed, the saved one is still to be tried
                state.value = SeerrState(error, signInPending = true)
                delay(1_000)
                state.value = SeerrState(success, signInPending = true)
            }
            Assert.assertTrue(awaitSeerrSignIn(state, 10_000))
            Assert.assertEquals(2_000, currentTime)
        }

    @Test
    fun `Stops waiting when the sign-in ends without a user`() =
        runTest {
            val state = MutableStateFlow(SeerrState(signInPending = true))
            launch {
                delay(500)
                state.value = SeerrState(signInPending = false)
            }
            Assert.assertFalse(awaitSeerrSignIn(state, 10_000))
            Assert.assertEquals(500, currentTime)
        }

    @Test
    fun `Gives up after the timeout`() =
        runTest {
            Assert.assertFalse(awaitSeerrSignIn(MutableStateFlow(SeerrState(signInPending = true)), 10_000))
            Assert.assertEquals(10_000, currentTime)
        }
}
