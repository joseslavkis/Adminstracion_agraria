package com.joseslavkis.agro.mobile.core.data.updates

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.time.Instant
import kotlin.coroutines.CoroutineContext

internal fun interface UpdateHttp {
    suspend fun get(
        url: String,
        etag: String?,
        maxBytes: Int,
    ): UpdateResponse
}

internal data class UpdateResponse(
    val status: Int,
    val body: String = "",
    val etag: String? = null,
    val retryAt: Instant? = null,
    val location: String? = null,
)

internal class InvalidUpdateResponse : IOException()

internal class GitHubUpdateHttp : UpdateHttp {
    override suspend fun get(
        url: String,
        etag: String?,
        maxBytes: Int,
    ): UpdateResponse {
        val context = currentCoroutineContext()
        return runInterruptible(Dispatchers.IO) { request(URI.create(url), etag, maxBytes, context) }
    }

    private fun request(
        start: URI,
        etag: String?,
        maxBytes: Int,
        context: CoroutineContext,
    ): UpdateResponse {
        var url = start
        repeat(MAX_REQUESTS) {
            context.ensureActive()
            if (!url.isAllowed()) throw InvalidUpdateResponse()
            val response = read(url, etag.takeIf { start == url }, maxBytes, context)
            if (response.location == null) return response
            url = redirectedAsset(url, response.location)
        }
        throw InvalidUpdateResponse()
    }

    private fun read(
        url: URI,
        etag: String?,
        maxBytes: Int,
        context: CoroutineContext,
    ): UpdateResponse {
        val connection = url.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = IO_TIMEOUT_MS
            connection.readTimeout = IO_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Agro-Mobile")
            etag?.let { connection.setRequestProperty("If-None-Match", it) }
            val status = connection.responseCode
            return UpdateResponse(
                status = status,
                body = if (status == HttpURLConnection.HTTP_OK) connection.text(maxBytes, context) else "",
                etag = connection.getHeaderField("ETag"),
                retryAt = connection.retryAt(),
                location = if (status in REDIRECT_STATUS) connection.getHeaderField("Location") else null,
            )
        } finally {
            connection.disconnect()
        }
    }
}

private fun HttpURLConnection.text(
    maxBytes: Int,
    context: CoroutineContext,
): String =
    inputStream.use { stream ->
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = stream.read(buffer)
        while (count != -1) {
            context.ensureActive()
            if (count > maxBytes - result.size()) throw InvalidUpdateResponse()
            result.write(buffer, 0, count)
            count = stream.read(buffer)
        }
        result.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }

private fun HttpURLConnection.retryAt(): Instant? {
    val seconds = getHeaderField("Retry-After")?.toLongOrNull()
    val reset = getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
    return when {
        seconds != null && seconds in 0..MAX_RETRY_SECONDS -> {
            Instant.now().plusSeconds(seconds)
        }

        getHeaderField("X-RateLimit-Remaining") == "0" && reset != null && reset in 0..MAX_RESET_EPOCH -> {
            Instant.ofEpochSecond(reset)
        }

        else -> {
            null
        }
    }
}

private fun URI.isAllowed(): Boolean {
    val validAuthority = host in ALLOWED_HOSTS && port == -1 && userInfo == null
    return scheme == "https" && validAuthority && fragment == null
}

private fun redirectedAsset(
    from: URI,
    location: String,
): URI {
    val target =
        try {
            from.resolve(location)
        } catch (_: IllegalArgumentException) {
            throw InvalidUpdateResponse()
        }
    if (from.host == "api.github.com" || !target.isAllowed() || target.host !in ASSET_HOSTS) {
        throw InvalidUpdateResponse()
    }
    return target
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
private const val IO_TIMEOUT_MS = 10_000
private const val MAX_REQUESTS = 3
private const val MAX_RETRY_SECONDS = 86_400L
private const val MAX_RESET_EPOCH = 253_402_300_799L
private const val HTTP_TEMPORARY_REDIRECT = 307
private const val HTTP_PERMANENT_REDIRECT = 308
