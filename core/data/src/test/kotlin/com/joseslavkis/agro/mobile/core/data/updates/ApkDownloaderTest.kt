package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ApkDownloaderTest {
    private val root = Files.createTempDirectory("agro-download-test").toFile()
    private val downloads = File(root, "updates")
    private val content = ByteArray(64) { index -> (index + 1).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private val metadata = metadata(content.size.toLong(), digest)

    @AfterTest
    fun removeTemporaryFiles() {
        root.deleteRecursively()
    }

    @Test
    fun downloadsCompleteApkWithReportedProgress() =
        runBlocking {
            val progress = mutableListOf<Long>()
            val transport = transport { _, _, emit -> content.toList().chunked(16).forEach { emit(it.toByteArray()) } }
            val result = ApkDownloader(downloads, transport).download(metadata) { progress.add(it) }

            val artifact = assertIs<UpdateDownloadResult.Downloaded>(result).update
            assertEquals(metadata, artifact.metadata)
            assertTrue(content.contentEquals(File(artifact.path).readBytes()))
            assertEquals(downloads.canonicalFile, File(artifact.path).parentFile.canonicalFile)
            assertEquals(listOf(16L, 32L, 48L, 64L), progress)
        }

    @Test
    fun rejectsIncompleteChecksumMismatchAndOversizedDownloadsAndCleansUp() =
        runBlocking {
            val incomplete =
                ApkDownloader(downloads, transport { _, _, emit -> emit(content.copyOf(15)) }).download(metadata) {}
            assertEquals(UpdateDownloadResult.Failed(UpdateDownloadFailure.SIZE_MISMATCH), incomplete)
            assertTrue(downloads.list().isEmpty())

            val altered = metadata.copy(sha256 = "0".repeat(64))
            val mismatch =
                ApkDownloader(downloads, transport { _, _, emit -> emit(content) }).download(altered) {}
            assertEquals(UpdateDownloadResult.Failed(UpdateDownloadFailure.CHECKSUM_MISMATCH), mismatch)
            assertTrue(downloads.list().isEmpty())

            val oversized =
                ApkDownloader(downloads, transport { _, _, emit -> emit(content + 1) }).download(metadata) {}
            assertEquals(UpdateDownloadResult.Failed(UpdateDownloadFailure.SIZE_MISMATCH), oversized)
            assertTrue(downloads.list().isEmpty())
        }

    @Test
    fun mapsNetworkAndTimeoutFailuresAndReturnsEmptyFileStore() =
        runBlocking {
            val reasons =
                listOf(
                    UpdateDownloadFailure.NETWORK,
                    UpdateDownloadFailure.TIMEOUT,
                    UpdateDownloadFailure.OFFLINE,
                )
            for (reason in reasons) {
                val failing =
                    transport { _, _, emit ->
                        emit(content.copyOf(7))
                        throw ArtifactTransportException(reason)
                    }
                assertEquals(
                    UpdateDownloadResult.Failed(reason),
                    ApkDownloader(downloads, failing).download(metadata) {},
                )
                assertTrue(downloads.list().isEmpty())
            }
        }

    @Test
    fun neverExceedsTheManifestOrConfiguredLimitAndDoesNotStartTransfer() =
        runBlocking {
            val started = AtomicBoolean(false)
            val transport = transport { _, _, _ -> started.set(true) }
            val tooLarge = metadata.copy(sizeBytes = 1025)
            val result = ApkDownloader(downloads, transport, maxBytes = 1024).download(tooLarge) {}
            assertEquals(UpdateDownloadResult.Failed(UpdateDownloadFailure.FILE_TOO_LARGE), result)
            assertFalse(started.get())
        }

    @Test
    fun cancelsInFlightDownloadAndDeletesThePartialApk() =
        runBlocking {
            val chunkWritten = CompletableDeferred<Unit>()
            val transport =
                transport { _, _, emit ->
                    emit(content.copyOf(10))
                    chunkWritten.complete(Unit)
                    awaitCancellation()
                }
            val downloader = ApkDownloader(downloads, transport)
            val pending = async { downloader.download(metadata) {} }
            chunkWritten.await()
            assertTrue(downloads.list().isNotEmpty())
            pending.cancelAndJoin()
            assertTrue(downloads.list().isEmpty())
        }

    @Test
    fun reportsStorageFailureAndDeletesTheFileOnDiscard() =
        runBlocking {
            val pathThatIsAFile = File(root, "unexpected-file").apply { writeText("occupied") }
            val neverOpened = transport { _, _, _ -> error("Must not start") }
            assertEquals(
                UpdateDownloadResult.Failed(UpdateDownloadFailure.STORAGE),
                ApkDownloader(pathThatIsAFile, neverOpened).download(metadata) {},
            )

            val downloader = ApkDownloader(downloads, transport { _, _, emit -> emit(content) })
            val artifact = assertIs<UpdateDownloadResult.Downloaded>(downloader.download(metadata) {}).update
            downloader.discard(artifact)
            assertFalse(File(artifact.path).exists())
        }

    private fun transport(block: suspend (String, Long, (ByteArray) -> Unit) -> Unit): ArtifactTransport =
        ArtifactTransport { url, expectedBytes, onChunk ->
            block(url, expectedBytes) { chunk -> onChunk(chunk, chunk.size) }
        }

    private fun metadata(
        size: Long,
        sha256: String,
    ): UpdateMetadata =
        UpdateMetadata(
            schemaVersion = 1,
            versionName = "1.1.0",
            versionCode = 3,
            applicationId = "com.joseslavkis.agro.mobile",
            minSdk = 34,
            downloadUrl = "https://github.com/example/agro/releases/download/v1.1.0/agro-v1.1.0.apk",
            sizeBytes = size,
            sha256 = sha256,
            publishedAt = "2026-12-26T12:00:00Z",
            releaseNotes = "Mejoras de estabilidad",
            signingCertificateSha256 = "a".repeat(64),
            sourceCommit = "a".repeat(40),
        )
}
