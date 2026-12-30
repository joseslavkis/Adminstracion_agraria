package com.joseslavkis.agro.mobile.updates

internal data class DownloadProgress(
    val fraction: Float?,
    val percent: Int?,
)

internal fun downloadProgress(
    downloadedBytes: Long,
    totalBytes: Long,
): DownloadProgress {
    if (totalBytes <= 0) return DownloadProgress(fraction = null, percent = null)
    val downloaded = downloadedBytes.coerceIn(0, totalBytes)
    val complete = downloaded == totalBytes
    val fraction =
        if (complete) {
            1f
        } else {
            (downloaded.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat().coerceAtMost(Math.nextDown(1f))
        }
    val percent =
        if (complete) {
            PERCENT
        } else {
            (downloaded.toDouble() * PERCENT / totalBytes.toDouble()).toInt().coerceIn(0, PERCENT - 1)
        }
    return DownloadProgress(fraction = fraction, percent = percent)
}

private const val PERCENT = 100
