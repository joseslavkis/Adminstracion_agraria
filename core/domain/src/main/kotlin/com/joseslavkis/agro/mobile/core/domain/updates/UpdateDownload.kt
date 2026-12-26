package com.joseslavkis.agro.mobile.core.domain.updates

enum class UpdateDownloadFailure {
    INVALID_URL,
    FILE_TOO_LARGE,
    OFFLINE,
    TIMEOUT,
    NETWORK,
    HTTP,
    SIZE_MISMATCH,
    CHECKSUM_MISMATCH,
    STORAGE,
}

data class DownloadedUpdate(
    val metadata: UpdateMetadata,
    val path: String,
)

sealed interface UpdateDownloadResult {
    data class Downloaded(
        val update: DownloadedUpdate,
    ) : UpdateDownloadResult

    data class Failed(
        val reason: UpdateDownloadFailure,
    ) : UpdateDownloadResult
}

fun interface UpdateDownloader {
    suspend fun download(
        metadata: UpdateMetadata,
        onProgress: (Long) -> Unit,
    ): UpdateDownloadResult

    fun discard(update: DownloadedUpdate): Boolean = false
}
