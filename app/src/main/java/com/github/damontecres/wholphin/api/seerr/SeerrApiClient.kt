package com.github.damontecres.wholphin.api.seerr

import com.github.damontecres.wholphin.api.seerr.infrastructure.ApiClient
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber

class SeerrApiClient(
    val baseUrl: String,
    private val apiKey: String?,
    okHttpClient: OkHttpClient,
) {
    private val cookieJar = SeerrCookieJar()

    private val client =
        okHttpClient
            .newBuilder()
            .cookieJar(cookieJar)
            // Avrana: Discover makes 7 requests at once, the default lets 5 through
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
            .addInterceptor {
                Timber.d("SeerrApiClient: ${it.request().method} ${it.request().url}")
                it.proceed(
                    it
                        .request()
                        .newBuilder()
                        .apply {
                            if (apiKey.isNotNullOrBlank()) header("X-Api-Key", apiKey)
                        }.build(),
                )
            }.build()

    val hasValidCredentials: Boolean
        get() =
            apiKey.isNotNullOrBlank() ||
                cookieJar.hasValidCredentials(baseUrl)

    private fun <T : ApiClient> create(initializer: (String, Call.Factory) -> T): Lazy<T> =
        lazy {
            initializer.invoke(baseUrl, client)
        }

    val authApi by create(::AuthApi)
    val blocklistApi by create(::BlocklistApi)
    val collectionApi by create(::CollectionApi)
    val issueApi by create(::IssueApi)
    val mediaApi by create(::MediaApi)
    val moviesApi by create(::MoviesApi)
    val otherApi by create(::OtherApi)
    val overrideruleApi by create(::OverrideruleApi)
    val personApi by create(::PersonApi)
    val publicApi by create(::PublicApi)
    val requestApi by create(::RequestApi)
    val searchApi by create(::SearchApi)
    val serviceApi by create(::ServiceApi)
    val settingsApi by create(::SettingsApi)
    val tmdbApi by create(::TmdbApi)
    val tvApi by create(::TvApi)
    val usersApi by create(::UsersApi)
    val watchlistApi by create(::WatchlistApi)

    /**
     * Avrana: sign in to Seerr with Jellyfin Quick Connect. Seerr starts a Quick Connect request on its
     * Jellyfin server, [authorize] approves the code as the Jellyfin user this app is signed in as, then
     * Seerr completes the sign-in and sets its session cookie in this client's cookie jar.
     */
    suspend fun quickConnectLogin(authorize: suspend (code: String) -> Boolean) {
        val base = baseUrl.removeSuffix("/")
        val json = "application/json".toMediaType()
        val initiate =
            post("$base/auth/jellyfin/quickconnect/initiate", "{}".toRequestBody(json))
        val code = initiate["code"]?.jsonPrimitive?.content
        val secret = initiate["secret"]?.jsonPrimitive?.content
        require(!code.isNullOrBlank() && !secret.isNullOrBlank()) { "Seerr did not return a Quick Connect code" }
        check(authorize(code)) { "Jellyfin did not approve the Quick Connect code" }
        val body =
            buildString {
                append("{\"secret\":")
                append(Json.encodeToString(secret))
                append('}')
            }
        post("$base/auth/jellyfin/quickconnect/authenticate", body.toRequestBody(json))
    }

    private suspend fun post(
        url: String,
        body: okhttp3.RequestBody,
    ) = withContext(Dispatchers.IO) {
        client
            .newCall(
                Request
                    .Builder()
                    .url(url)
                    .post(body)
                    .build(),
            ).execute()
            .use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) {
                    throw com.github.damontecres.wholphin.api.seerr.infrastructure.ClientException(
                        "Seerr Quick Connect failed: HTTP ${response.code}",
                        response.code,
                    )
                }
                Json.parseToJsonElement(text.ifBlank { "{}" }).jsonObject
            }
    }
}

private class SeerrCookieJar : CookieJar {
    private val cookies = mutableMapOf<String, List<Cookie>>()

    override fun saveFromResponse(
        url: HttpUrl,
        cookies: List<Cookie>,
    ) {
        cookies
            .filter { it.name == "connect.sid" }
            .groupBy { it.domain }
            .forEach { (domain, cookies) ->
                this.cookies[domain] = cookies
            }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = this.cookies[url.host].orEmpty()

    fun hasValidCredentials(baseUrl: String): Boolean =
        baseUrl.toHttpUrlOrNull()?.host?.let { domain ->
            cookies[domain]?.any { it.expiresAt > System.currentTimeMillis() }
        } == true
}
