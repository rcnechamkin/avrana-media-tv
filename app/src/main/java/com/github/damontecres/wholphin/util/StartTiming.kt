package com.github.damontecres.wholphin.util

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Avrana: how long the steps of something took, for the log. Name the steps after what is done, never after what it is
 * done with: the log must not tell what someone watches, or where.
 */
class StepTimer(
    timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val start = timeSource.markNow()
    private val steps = mutableListOf<Pair<String, Duration>>()
    private var total = Duration.ZERO

    /** Everything since the previous step, or the start, was for this one */
    fun step(name: String) {
        val now = start.elapsedNow()
        steps.add(name to now - total)
        total = now
    }

    override fun toString(): String =
        (steps + ("total" to total)).joinToString { (name, duration) -> "$name ${duration.inWholeMilliseconds} ms" }
}

/**
 * Avrana: the time from asking for a video until its first frame is shown
 */
class FirstFrameTimer(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private var started: TimeMark? = null
    private var loaded = false

    /** Something is going to be played. The previous video may stay on the screen for now. */
    @Synchronized
    fun start() {
        started = timeSource.markNow()
        loaded = false
    }

    /** The player has the new video, so frames are its own from here on */
    @Synchronized
    fun loaded() {
        loaded = true
    }

    /** @return the time it took, or null if this isn't the first frame of what was started */
    @Synchronized
    fun firstFrame(): Duration? {
        if (!loaded) return null
        return started?.elapsedNow().also { started = null }
    }
}

/** Does something the first time only */
class Once {
    private val done = AtomicBoolean(false)

    fun run(block: () -> Unit) {
        if (done.compareAndSet(false, true)) block()
    }
}
