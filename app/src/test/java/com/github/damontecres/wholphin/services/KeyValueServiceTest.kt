package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.test.InMemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyValueServiceTest {
    private val service = KeyValueService(InMemoryPreferences())

    @Test
    fun `Removing a key leaves the others`() =
        runBlocking {
            service.save("a", 1.5f)
            service.save("b", 2f)
            service.remove("a")
            service.remove("missing")

            assertNull(service.get<Float>("a").first())
            assertEquals(2f, service.get<Float>("b").first())
        }
}
