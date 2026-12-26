package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloader
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal fun interface ArtifactTransport {
    suspend fun download(
        url: String,
        expectedBytes: Long,
        onChunk: (ByteArray, Int) -> Unit,
    )
}

internal class ArtifactTransportException(
    val failure: UpdateDownloadFailure,
    cause: Throwable? = null,
) : Exception(cause)

class ApkDownloader internal constructor(
    private val directory: File,
    private val transport: ArtifactTransport = HttpsArtifactTransport(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxBytes: Long = MAX_APK_BYTES,
) : UpdateDownloader {
    constructor(cacheDirectory: File) : this(cacheDirectory, HttpsArtifactTransport())

    override suspend fun download(
        metadata: UpdateMetadata,
        onProgress: (Long) -> Unit,
    ): UpdateDownloadResult {
        if (metadata.sizeBytes !in 1..maxBytes) return UpdateDownloadResult.Failed(UpdateDownloadFailure.FILE_TOO_LARGE)
        return withContext(ioDispatcher) { downloadOnIo(metadata, onProgress) }
    }

    private suspend fun downloadOnIo(
        metadata: UpdateMetadata,
        onProgress: (Long) -> Unit,
    ): UpdateDownloadResult {
        val target = createTarget() ?: return UpdateDownloadResult.Failed(UpdateDownloadFailure.STORAGE)
        return try {
            val result = receive(metadata, target, onProgress)
            if (result is UpdateDownloadResult.Failed) target.delete()
            result
        } catch (failure: ArtifactTransportException) {
            target.delete()
            UpdateDownloadResult.Failed(failure.failure)
        } catch (_: SizeExceeded) {
            target.delete()
            UpdateDownloadResult.Failed(UpdateDownloadFailure.SIZE_MISMATCH)
        } catch (_: StorageFailure) {
            target.delete()
            UpdateDownloadResult.Failed(UpdateDownloadFailure.STORAGE)
        } catch (_: IOException) {
            target.delete()
            UpdateDownloadResult.Failed(UpdateDownloadFailure.STORAGE)
        } catch (canceled: CancellationException) {
            target.delete()
            throw canceled
        }
    }

    private fun createTarget(): File? {
        if (!directory.isDirectory && !directory.mkdirs()) return null
        return try {
            File.createTempFile(FILE_PREFIX, ".apk", directory)
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun receive(
        metadata: UpdateMetadata,
        target: File,
        onProgress: (Long) -> Unit,
    ): UpdateDownloadResult {
        var bytes = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedOutputStream(FileOutputStream(target)).use { output ->
            transport.download(metadata.downloadUrl, metadata.sizeBytes) { chunk, count ->
                if (count <= 0 || count > metadata.sizeBytes - bytes) throw SizeExceeded()
                try {
                    output.write(chunk, 0, count)
                } catch (cause: IOException) {
                    throw StorageFailure(cause)
                }
                digest.update(chunk, 0, count)
                bytes += count
                onProgress(bytes)
            }
        }
        val digestHex = digest.digest().toHex()
        val problem =
            when {
                bytes != metadata.sizeBytes -> UpdateDownloadFailure.SIZE_MISMATCH
                !digestHex.equals(metadata.sha256, ignoreCase = true) -> UpdateDownloadFailure.CHECKSUM_MISMATCH
                else -> null
            }
        return problem?.let(UpdateDownloadResult::Failed)
            ?: UpdateDownloadResult.Downloaded(DownloadedUpdate(metadata, target.absolutePath))
    }

    override fun discard(update: DownloadedUpdate): Boolean {
        val target = File(update.path)
        return belongsToCache(target) && target.delete()
    }

    private fun belongsToCache(target: File): Boolean {
        val expectedDirectory = canonicalDirectory() ?: return false
        val parent =
            try {
                target.canonicalFile.parentFile
            } catch (_: IOException) {
                null
            }
        return parent == expectedDirectory && target.name.startsWith(FILE_PREFIX) && target.name.endsWith(".apk")
    }

    private fun canonicalDirectory(): File? =
        try {
            directory.canonicalFile
        } catch (_: IOException) {
            null
        }
}

private class SizeExceeded : Exception()

private class StorageFailure(
    cause: IOException,
) : Exception(cause)

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private const val FILE_PREFIX = "agro-update-"
private const val MAX_APK_BYTES = 256L * 1024 * 1024
