package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.util.Version
import org.junit.Assert
import org.junit.Test

class MigrationBaselineTest {
    private fun assertBaseline(
        expected: String,
        recorded: String?,
        previous: String?,
        previousCode: Long,
        usesOwnVersions: Boolean = true,
    ) = Assert.assertEquals(
        Version.fromString(expected),
        previousUpstreamVersion(recorded, previous, previousCode, usesOwnVersions),
    )

    @Test
    fun `Upstream builds use their own version`() {
        assertBaseline("1.0.9", null, "1.0.9", 60, usesOwnVersions = false)
        assertBaseline("0.0.0", null, null, -1, usesOwnVersions = false)
        assertBaseline("0.4.1", "0.4.1", "0.4.1", 20, usesOwnVersions = false)
    }

    @Test
    fun `New install runs every step`() {
        assertBaseline("0.0.0", null, null, -1)
    }

    @Test
    fun `Recorded upstream version wins over the app's own version`() {
        assertBaseline("1.1.2-74-g0c2b871a", "1.1.2-74-g0c2b871a", "0.4.6", 1406)
    }

    @Test
    fun `Releases that did not record it don't repeat old steps`() {
        val previous = previousUpstreamVersion(null, "0.4.5", 1405, true)
        // The newest step in AppUpgradeHandler when those were released
        Assert.assertFalse(previous.isEqualOrBefore(Version.fromString("1.1.2-23-g0")))
    }

    @Test
    fun `Builds from before Avrana's own numbers use the upstream one they had`() {
        assertBaseline("1.0.9-3-gabc1234", null, "1.0.9-3-gabc1234", 61)
    }
}
