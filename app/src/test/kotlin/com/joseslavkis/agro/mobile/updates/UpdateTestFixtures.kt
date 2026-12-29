package com.joseslavkis.agro.mobile.updates

import android.content.Intent
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.PublishedRelease
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloader
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext

internal const val TEST_FINGERPRINT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

internal fun testInstalledApp(): InstalledApp =
    InstalledApp(
        applicationId = "com.joseslavkis.agro.mobile",
        versionCode = 2,
        sdk = 34,
        signingCertificateSha256 = TEST_FINGERPRINT,
    )

internal fun testInstalledVersion() = InstalledVersion("0.1.0", testInstalledApp())

internal fun testMetadata(
    versionName: String = "1.1.0",
    versionCode: Long = 3,
    minSdk: Int = 34,
): UpdateMetadata {
    val tag = "v$versionName"
    return UpdateMetadata(
        schemaVersion = 1,
        versionName = versionName,
        versionCode = versionCode,
        applicationId = testInstalledApp().applicationId,
        minSdk = minSdk,
        downloadUrl = "https://github.com/example/agro/releases/download/$tag/agro-$tag.apk",
        sizeBytes = 2048,
        sha256 = "b".repeat(64),
        publishedAt = "2026-12-26T12:00:00Z",
        releaseNotes = "Correcciones de estabilidad y mejoras de uso.",
        signingCertificateSha256 = TEST_FINGERPRINT,
        sourceCommit = "c".repeat(40),
    )
}

internal fun testRelease(
    metadata: UpdateMetadata = testMetadata(),
    tag: String = "v${metadata.versionName}",
): PublishedRelease = PublishedRelease(tag, prerelease = false, metadata = metadata)

internal class ControlledReleaseSource(
    var feed: ReleaseFeed = ReleaseFeed.Published(emptyList()),
) : ReleaseSource {
    val channels = mutableListOf<UpdateChannel>()

    override suspend fun published(channel: UpdateChannel): ReleaseFeed {
        channels += channel
        return feed
    }
}

internal class SuspendingReleaseSource(
    var feed: ReleaseFeed = ReleaseFeed.Published(emptyList()),
) : ReleaseSource {
    val channels = mutableListOf<UpdateChannel>()
    var calls = 0
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun published(channel: UpdateChannel): ReleaseFeed {
        calls += 1
        channels += channel
        gate?.await()
        return feed
    }
}

internal class MutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

internal class InMemoryUpdateCheckStore(
    var record: UpdateCheckRecord = UpdateCheckRecord(),
) : UpdateCheckStore {
    val writes = mutableListOf<UpdateCheckRecord>()
    var failWrites = false

    override fun read(): UpdateCheckRecord = record

    override fun write(record: UpdateCheckRecord) {
        if (failWrites) throw java.io.IOException("Test preference write failed")
        this.record = record
        writes += record
    }
}

internal class QueuedDispatcher : CoroutineDispatcher() {
    private val tasks = ArrayDeque<Runnable>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        tasks.addLast(block)
    }

    fun drain() {
        while (tasks.isNotEmpty()) {
            tasks.removeFirst().run()
        }
    }
}

internal class ControlledDownloader : UpdateDownloader {
    val requested = mutableListOf<UpdateMetadata>()
    val discarded = mutableListOf<DownloadedUpdate>()
    var onDownload: suspend (UpdateMetadata, (Long) -> Unit) -> UpdateDownloadResult = { metadata, _ ->
        UpdateDownloadResult.Downloaded(DownloadedUpdate(metadata, "/cache/agro-update.apk"))
    }

    override suspend fun download(
        metadata: UpdateMetadata,
        onProgress: (Long) -> Unit,
    ): UpdateDownloadResult {
        requested += metadata
        return onDownload(metadata, onProgress)
    }

    override fun discard(update: DownloadedUpdate): Boolean {
        discarded += update
        return true
    }
}

internal class ControlledInstaller : UpdateInstaller {
    val installState = MutableStateFlow<InstallState>(InstallState.Idle)
    override val state: StateFlow<InstallState> = installState
    override var canRequestPackageInstalls: Boolean = false
    val installs = mutableListOf<Pair<DownloadedUpdate, InstalledApp>>()
    var onInstall: (DownloadedUpdate, InstalledApp) -> InstallState = { _, _ -> InstallState.Installing }

    override fun permissionSettingsIntent(): Intent = error("Permission settings intent is not used in JVM tests")

    override fun install(
        update: DownloadedUpdate,
        installed: InstalledApp,
    ): Boolean {
        installs += update to installed
        val next = onInstall(update, installed)
        installState.value = next
        return next is InstallState.Installing
    }
}

internal fun testDependencies(
    service: UpdateService? = UpdateService(ControlledReleaseSource()),
    installed: InstalledVersion? = testInstalledVersion(),
    downloader: ControlledDownloader = ControlledDownloader(),
    installer: ControlledInstaller = ControlledInstaller(),
    ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
): UpdateDependencies =
    UpdateDependencies(
        installed = installed,
        service = service,
        downloader = downloader,
        installer = installer,
        ioDispatcher = ioDispatcher,
    )

internal const val UPDATE_REPOSITORY = "joseslavkis/Adminstracion_agraria"
