package com.github.damontecres.wholphin.ui.playback

import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.AppPreference.Companion.MEGA_BIT
import org.junit.Assert
import org.junit.Test

class QualityPolicyTest {
    private val limit = 100 * MEGA_BIT
    private val source = (20 * MEGA_BIT).toInt()

    private fun policy() = QualityPolicy(AppPreference.bitrateValues)

    /** Stalls at each of the times for a while, and ends just after the last one started */
    private fun QualityPolicy.stall(
        vararg startMs: Long,
        durationMs: Long = 1_000,
    ) {
        startMs.forEachIndexed { index, start ->
            onBuffering(start)
            if (index < startMs.lastIndex) onReady(start + durationMs)
        }
    }

    private fun startedPolicy() = policy().apply { onReady(0) }

    @Test
    fun `Counts stalls within the window`() {
        listOf(
            longArrayOf(10_000, 20_000) to false,
            longArrayOf(10_000, 20_000, 30_000) to true,
            longArrayOf(10_000, 20_000, 129_000) to true,
            // The first one ended 2 minutes before
            longArrayOf(10_000, 20_000, 131_000) to false,
        ).forEach { (stalls, expected) ->
            val policy = startedPolicy()
            policy.stall(*stalls)
            Assert.assertEquals(stalls.toList().toString(), expected, policy.stepDown(stalls.last(), limit, source) != null)
        }
    }

    @Test
    fun `Adds up the time stalled within the window`() {
        val policy = startedPolicy()
        policy.stall(10_000, 60_000, durationMs = 15_000)
        Assert.assertEquals(5_000, policy.remainingMs(60_000))
        Assert.assertNull(policy.stepDown(64_999, limit, source))
        Assert.assertNotNull(policy.stepDown(65_000, limit, source))

        // Only 5 of the first 15 seconds still count
        val later = startedPolicy()
        later.stall(10_000, 140_000, durationMs = 15_000)
        Assert.assertEquals(15_000, later.remainingMs(140_000))
    }

    @Test
    fun `Ignores buffering at the start and after seeking`() {
        val policy = policy()
        policy.onBuffering(0)
        Assert.assertFalse(policy.isStalled)
        policy.onReady(60_000)
        repeat(5) {
            val now = 61_000L + it * 5_000
            policy.expectBuffering(now)
            policy.onBuffering(now)
            Assert.assertFalse(policy.isStalled)
            policy.onReady(now + 4_000)
        }
        Assert.assertNull(policy.stepDown(90_000, limit, source))
    }

    @Test
    fun `Seeking or pausing ends a stall`() {
        val policy = startedPolicy()
        policy.onBuffering(10_000)
        policy.expectBuffering(12_000)
        Assert.assertEquals(18_000, policy.remainingMs(50_000))
        policy.onReady(50_000)
        policy.onBuffering(51_000)
        policy.pauseStall(54_000)
        Assert.assertEquals(15_000, policy.remainingMs(80_000))
    }

    @Test
    fun `Steps down once per item`() {
        val policy = startedPolicy()
        policy.stall(1_000, 3_000, 5_000)
        Assert.assertEquals(15 * MEGA_BIT, policy.stepDown(5_000, limit, source))
        Assert.assertNull(policy.stepDown(5_000, 15 * MEGA_BIT, source))

        policy.reset()
        Assert.assertNull(policy.stepDown(6_000, limit, source))
        policy.onReady(6_000)
        policy.stall(7_000, 9_000, 11_000)
        Assert.assertEquals(15 * MEGA_BIT, policy.stepDown(11_000, limit, source))
    }

    @Test
    fun `Picks a lower value than what is played`() {
        fun check(
            limit: Long,
            source: Long?,
            expected: Long?,
        ) {
            val policy = startedPolicy()
            policy.stall(1_000, 3_000, 5_000)
            Assert.assertEquals("limit=$limit, source=$source", expected, policy.stepDown(5_000, limit, source?.toInt()))
        }
        // The limit is what holds the quality back
        check(100 * MEGA_BIT, 120 * MEGA_BIT, 80 * MEGA_BIT)
        check(10 * MEGA_BIT, 20 * MEGA_BIT, 8 * MEGA_BIT)
        // The source is under the limit, and also under the next value below it
        check(100 * MEGA_BIT, 20 * MEGA_BIT, 15 * MEGA_BIT)
        check(100 * MEGA_BIT, 4 * MEGA_BIT, 3 * MEGA_BIT)
        // 20 is hardly less
        check(100 * MEGA_BIT, 21 * MEGA_BIT, 15 * MEGA_BIT)
        // Nothing lower to go to
        check(500 * 1024L, 20 * MEGA_BIT, null)
        check(100 * MEGA_BIT, 400 * 1024L, null)
        check(100 * MEGA_BIT, null, null)
    }

    @Test
    fun `A change while playing only excuses buffering that starts soon`() {
        val policy = startedPolicy()
        policy.expectBufferingSoon(10_000)
        policy.onBuffering(14_000)
        Assert.assertFalse(policy.isStalled)
        // Paused and resumed meanwhile
        policy.onBuffering(30_000)
        Assert.assertFalse(policy.isStalled)
        policy.onReady(31_000)

        policy.expectBufferingSoon(40_000)
        policy.onBuffering(45_000)
        Assert.assertTrue(policy.isStalled)
    }

    @Test
    fun `Pausing during a stall doesn't make it several`() {
        val policy = startedPolicy()
        repeat(4) {
            policy.onBuffering(10_000L + it * 5_000)
            policy.pauseStall(11_000L + it * 5_000)
        }
        Assert.assertEquals(16_000, policy.remainingMs(30_000))
        policy.onReady(31_000)
        policy.stall(40_000, 50_000)
        Assert.assertEquals(0, policy.remainingMs(50_000))
    }
}
