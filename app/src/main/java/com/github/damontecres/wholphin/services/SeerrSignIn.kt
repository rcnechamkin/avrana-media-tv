package com.github.damontecres.wholphin.services

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wait until the Seerr sign-in that runs at app start has finished, at most [timeoutMillis]
 *
 * Returns right away if no sign-in is running, such as for a user without Seerr.
 *
 * @return whether there is a signed-in Seerr user
 */
suspend fun awaitSeerrSignIn(
    connection: Flow<SeerrState>,
    timeoutMillis: Long,
): Boolean {
    val settled = withTimeoutOrNull(timeoutMillis) { connection.first { it.signInSettled } }
    return settled?.connection is SeerrConnectionStatus.Success
}
