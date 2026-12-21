package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.util.Version

/** versionCode of the first Avrana release with its own version numbers; upstream-derived codes stay far below it */
private const val FIRST_AVRANA_VERSION_CODE = 1000L

/** The upstream version that Avrana 0.4.0 to 0.4.5 were built from; they did not record it */
private const val UNRECORDED_UPSTREAM_VERSION = "1.1.2-30-g9a63c016"

/**
 * The upstream version that was last running on this device, which decides the upgrade steps that still have to run
 *
 * Upgrade steps are keyed by upstream versions. Avrana's own version numbers are much lower, so comparing those would
 * repeat nearly every step, and reset the settings they touch, on every Avrana update.
 *
 * @param recordedUpstream the upstream version saved by the previous run, if any
 * @param previousVersion the app version saved by the previous run, or null on a new install
 * @param usesOwnVersions whether this build has its own version numbers instead of upstream's
 */
fun previousUpstreamVersion(
    recordedUpstream: String?,
    previousVersion: String?,
    previousVersionCode: Long,
    usesOwnVersions: Boolean,
): Version =
    when {
        !usesOwnVersions || previousVersion == null -> Version.fromString(previousVersion ?: "0.0.0")
        recordedUpstream != null -> Version.fromString(recordedUpstream)
        previousVersionCode >= FIRST_AVRANA_VERSION_CODE -> Version.fromString(UNRECORDED_UPSTREAM_VERSION)
        else -> Version.fromString(previousVersion)
    }
