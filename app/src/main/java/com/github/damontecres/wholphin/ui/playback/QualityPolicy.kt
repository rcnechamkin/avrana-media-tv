package com.github.damontecres.wholphin.ui.playback

/**
 * Decides when a connection is too weak for the quality being played, and which bitrate to try instead
 *
 * Counts how often and how long playback stalled recently. Times are milliseconds from a clock that only moves forward.
 * Not thread safe.
 *
 * @param bitrates the possible limits in ascending order
 * @param maxStalls this many stalls within [windowMs] are too many
 * @param maxStalledMs being stalled for this long in total within [windowMs] is too long
 */
class QualityPolicy(
    private val bitrates: List<Long>,
    private val maxStalls: Int = 3,
    private val maxStalledMs: Long = 20_000,
    private val windowMs: Long = 120_000,
) {
    private class Stall(
        val startMs: Long,
        var endMs: Long? = null,
    )

    private val stalls = ArrayDeque<Stall>()
    private var bufferingExpected = true
    private var steppedDown = false

    val isStalled: Boolean get() = stalls.lastOrNull()?.let { it.endMs == null } == true

    /** Another item is starting */
    fun reset() {
        stalls.clear()
        bufferingExpected = true
        steppedDown = false
    }

    /** Whatever is buffered next until [onReady] was asked for, such as by seeking, so it isn't the connection's fault */
    fun expectBuffering(nowMs: Long) {
        endStall(nowMs)
        bufferingExpected = true
    }

    fun onBuffering(nowMs: Long) {
        if (!bufferingExpected && !isStalled) stalls.addLast(Stall(nowMs))
    }

    fun onReady(nowMs: Long) {
        endStall(nowMs)
        bufferingExpected = false
    }

    /** Nobody is waiting for the video any more, for example because it was paused */
    fun endStall(nowMs: Long) {
        if (isStalled) stalls.last().endMs = nowMs
    }

    /** How much longer the current stall can last until it is too long, at most 0 if playback stalled too much already */
    fun remainingMs(nowMs: Long): Long {
        val windowStart = nowMs - windowMs
        stalls.removeAll { stall -> stall.endMs?.let { it <= windowStart } == true }
        if (stalls.size >= maxStalls) return 0
        return maxStalledMs - stalls.sumOf { (it.endMs ?: nowMs) - maxOf(it.startMs, windowStart) }
    }

    /**
     * The lower limit to use from now on, or null to leave the quality as it is. Gives a limit only once per item.
     *
     * @param limit the limit in effect
     * @param sourceBitrate the bitrate of the original video, if known
     */
    fun stepDown(
        nowMs: Long,
        limit: Long,
        sourceBitrate: Int?,
    ): Long? {
        if (steppedDown || remainingMs(nowMs) > 0) return null
        return lowerBitrate(limit, sourceBitrate)?.also { steppedDown = true }
    }

    /**
     * The next value below what is being played, which is the original if that is already under the limit.
     * Skips values so close to it that converting the video would hardly help.
     */
    private fun lowerBitrate(
        limit: Long,
        sourceBitrate: Int?,
    ): Long? {
        if (sourceBitrate == null || sourceBitrate <= 0) return null
        val current = minOf(limit, sourceBitrate.toLong())
        return bitrates.lastOrNull { it * 5 <= current * 4 }
    }
}
