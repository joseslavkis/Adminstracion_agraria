package com.joseslavkis.agro.mobile.core.data.updates

import java.net.HttpURLConnection
import java.net.URI

internal object GitHubHttpsPolicy {
    fun configure(
        connection: HttpURLConnection,
        accept: String,
    ) {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = IO_TIMEOUT_MS
        connection.readTimeout = IO_TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "Agro-Mobile")
    }

    fun isAllowed(uri: URI): Boolean {
        val authorityAllowed = uri.host in ALLOWED_HOSTS && uri.port == -1 && uri.userInfo == null
        return uri.scheme == "https" && authorityAllowed && uri.fragment == null
    }

    fun isArtifactSource(uri: URI): Boolean = isAllowed(uri) && uri.host == "github.com"

    fun redirectStatus(status: Int): Boolean = status in REDIRECT_STATUS

    fun resolveAssetRedirect(
        from: URI,
        location: String?,
    ): URI? {
        if (from.host == "api.github.com" || location == null) return null
        val target =
            try {
                from.resolve(location)
            } catch (_: IllegalArgumentException) {
                null
            }
        return target?.takeIf { isAllowed(it) && it.host in ASSET_HOSTS }
    }

    const val MAX_REQUESTS = 3
    const val IO_TIMEOUT_MS = 10_000
}

private val REDIRECT_STATUS =
    setOf(
        HttpURLConnection.HTTP_MOVED_PERM,
        HttpURLConnection.HTTP_MOVED_TEMP,
        HttpURLConnection.HTTP_SEE_OTHER,
        HTTP_TEMPORARY_REDIRECT,
        HTTP_PERMANENT_REDIRECT,
    )
private val ASSET_HOSTS = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
private val ALLOWED_HOSTS = ASSET_HOSTS + setOf("api.github.com", "github.com")
private const val HTTP_TEMPORARY_REDIRECT = 307
private const val HTTP_PERMANENT_REDIRECT = 308
