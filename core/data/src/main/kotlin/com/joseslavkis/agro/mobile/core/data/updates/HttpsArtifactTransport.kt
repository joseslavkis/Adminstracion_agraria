package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import kotlin.coroutines.CoroutineContext

internal class HttpsArtifactTransport : ArtifactTransport {
    override suspend fun download(
        url: String,
        expectedBytes: Long,
        onChunk: (ByteArray, Int) -> Unit,
    ) {
        val context = currentCoroutineContext()
        runInterruptible(Dispatchers.IO) { transfer(url, expectedBytes, onChunk, context) }
    }

    private fun transfer(
        url: String,
        expectedBytes: Long,
        onChunk: (ByteArray, Int) -> Unit,
        context: CoroutineContext,
    ) {
        var current = parseArtifactUrl(url)
        repeat(GitHubHttpsPolicy.MAX_REQUESTS) {
            context.ensureActive()
            val connection = current.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                GitHubHttpsPolicy.configure(connection, "application/octet-stream")
                connection.setRequestProperty("Accept-Encoding", "identity")
                val status = connection.responseCode
                if (GitHubHttpsPolicy.redirectStatus(status)) {
                    val location = connection.getHeaderField("Location")
                    current = GitHubHttpsPolicy.resolveAssetRedirect(current, location)
                        ?: fail(UpdateDownloadFailure.INVALID_URL)
                    return@repeat
                }
                if (status != HttpURLConnection.HTTP_OK) fail(UpdateDownloadFailure.HTTP)
                val announced = connection.contentLengthLong
                if (announced >= 0 && announced != expectedBytes) fail(UpdateDownloadFailure.SIZE_MISMATCH)
                connection.inputStream.use { input -> readChunks(input, onChunk, context) }
                return
            } catch (timeout: SocketTimeoutException) {
                fail(UpdateDownloadFailure.TIMEOUT, timeout)
            } catch (unreachable: UnknownHostException) {
                fail(UpdateDownloadFailure.OFFLINE, unreachable)
            } catch (refused: ConnectException) {
                fail(UpdateDownloadFailure.OFFLINE, refused)
            } catch (network: IOException) {
                fail(UpdateDownloadFailure.NETWORK, network)
            } finally {
                connection.disconnect()
            }
        }
        fail(UpdateDownloadFailure.NETWORK)
    }

    private fun parseArtifactUrl(url: String): URI {
        val parsed =
            try {
                URI.create(url)
            } catch (invalid: IllegalArgumentException) {
                fail(UpdateDownloadFailure.INVALID_URL, invalid)
            }
        if (!GitHubHttpsPolicy.isArtifactSource(parsed)) fail(UpdateDownloadFailure.INVALID_URL)
        return parsed
    }
}

private fun fail(
    reason: UpdateDownloadFailure,
    cause: Throwable? = null,
): Nothing = throw ArtifactTransportException(reason, cause)

private fun readChunks(
    input: InputStream,
    onChunk: (ByteArray, Int) -> Unit,
    context: CoroutineContext,
) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        context.ensureActive()
        val count = input.read(buffer)
        if (count == -1) return
        if (count > 0) onChunk(buffer, count)
    }
}
