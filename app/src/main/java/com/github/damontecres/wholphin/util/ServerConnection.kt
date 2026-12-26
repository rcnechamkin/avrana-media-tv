package com.github.damontecres.wholphin.util

import kotlinx.coroutines.CancellationException
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidContentException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import java.io.IOException

/** Avrana: what is known about reaching the current user's server */
enum class ServerConnection {
    /** The server has accepted the user */
    CONNECTED,

    /** Signed in from what is saved on the device, and the server hasn't answered yet */
    UNCONFIRMED,

    /** The server can't be reached */
    OFFLINE,
}

/**
 * Whether this means that the server couldn't be reached, as opposed to it refusing the request.
 *
 * A proxy in front of a server that is down answers with a 5xx status or its own page.
 */
val Throwable.isServerUnreachable: Boolean
    get() =
        when (this) {
            is CancellationException -> false
            is InvalidStatusException -> status in 502..504 || status in 520..530
            is InvalidContentException -> false
            is ApiClientException -> true
            is IOException -> true
            else -> false
        }
