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

private fun invalidResponse(): Nothing = throw InvalidUpdateResponse()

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
        repeat(GitHubHttpsPolicy.MAX_REQUESTS) {
            context.ensureActive()
            if (!GitHubHttpsPolicy.isAllowed(url)) invalidResponse()
            val response = read(url, etag.takeIf { start == url }, maxBytes, context)
            if (response.location == null) return response
            url = GitHubHttpsPolicy.resolveAssetRedirect(url, response.location) ?: invalidResponse()
        }
        invalidResponse()
    }

    private fun read(
        url: URI,
        etag: String?,
        maxBytes: Int,
        context: CoroutineContext,
    ): UpdateResponse {
        val connection = url.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            GitHubHttpsPolicy.configure(connection, "application/vnd.github+json")
            etag?.let { connection.setRequestProperty("If-None-Match", it) }
            val status = connection.responseCode
            val location =
                if (GitHubHttpsPolicy.redirectStatus(status)) {
                    connection.getHeaderField("Location")
                } else {
                    null
                }
            return UpdateResponse(
                status = status,
                body = if (status == HttpURLConnection.HTTP_OK) connection.text(maxBytes, context) else "",
                etag = connection.getHeaderField("ETag"),
                retryAt = connection.retryAt(),
                location = location,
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

private const val MAX_RETRY_SECONDS = 86_400L
private const val MAX_RESET_EPOCH = 253_402_300_799L
