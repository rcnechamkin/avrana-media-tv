package com.github.damontecres.wholphin.services

import androidx.media3.exoplayer.ExoPlayer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class PlaybackLifecycleObserverTest {
    private val player =
        mockk<ExoPlayer>(relaxed = true) {
            every { isPlaying } returns true
            every { isReleased } returns false
        }
    private val playerFactory = mockk<PlayerFactory> { every { currentPlayer } returns player }
    private val observer = PlaybackLifecycleObserver(mockk(), playerFactory, mockk(relaxed = true))

    private fun leaveAndReturn(sleepExpired: Boolean) {
        observer.onPause(mockk())
        every { playerFactory.sleepExpired } returns sleepExpired
        observer.onResume(mockk())
    }

    @Test
    fun `Returning to the app resumes playback`() {
        leaveAndReturn(sleepExpired = false)
        verify(exactly = 1) { player.play() }
    }

    @Test
    fun `Returning to the app after the sleep timer ran out stays paused`() {
        leaveAndReturn(sleepExpired = true)
        verify(exactly = 0) { player.play() }
    }
}
