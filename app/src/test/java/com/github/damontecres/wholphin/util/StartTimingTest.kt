package com.github.damontecres.wholphin.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class StartTimingTest {
    private val time = TestTimeSource()

    @Test
    fun `The first frame is measured once per start`() {
        val timer = FirstFrameTimer(time)
        assertNull(timer.firstFrame())

        timer.start()
        time += 300.milliseconds
        timer.loaded()
        time += 200.milliseconds
        assertEquals(500.milliseconds, timer.firstFrame())
        // Such as after seeking
        time += 100.milliseconds
        assertNull(timer.firstFrame())
        timer.loaded()
        assertNull(timer.firstFrame())
    }

    @Test
    fun `A frame of the previous video doesn't count`() {
        val timer = FirstFrameTimer(time)
        timer.start()
        timer.loaded()
        time += 50.milliseconds
        // The next one is asked for before the first one showed anything
        timer.start()
        time += 100.milliseconds
        assertNull(timer.firstFrame())
        timer.loaded()
        time += 100.milliseconds
        assertEquals(200.milliseconds, timer.firstFrame())
    }

    @Test
    fun `Steps are measured from the previous one`() {
        val timer = StepTimer(time)
        time += 10.milliseconds
        timer.step("first")
        time += 30.milliseconds
        timer.step("second")
        assertEquals("first 10 ms, second 30 ms, total 40 ms", timer.toString())
    }

    @Test
    fun `Once is only once`() {
        val once = Once()
        var count = 0
        repeat(3) { once.run { count++ } }
        assertEquals(1, count)
    }
}
