package com.joseslavkis.agro.mobile.updates

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateDownloadProgressTest {
    @Test
    fun percentageNeverRoundsUpToFullBeforeCompletion() {
        assertEquals(DownloadProgress(fraction = 0f, percent = 0), downloadProgress(0, 1000))
        assertEquals(DownloadProgress(fraction = 0.5f, percent = 50), downloadProgress(500, 1000))

        val almostComplete = downloadProgress(999, 1000)
        assertEquals(99, almostComplete.percent)
        assertTrue(almostComplete.fraction != null && almostComplete.fraction < 1f)
        assertEquals(99, downloadProgress(2047, 2048).percent)
        assertEquals(DownloadProgress(fraction = 1f, percent = 100), downloadProgress(1000, 1000))
    }

    @Test
    fun unknownTotalUsesIndeterminateProgress() {
        assertEquals(DownloadProgress(fraction = null, percent = null), downloadProgress(0, 0))
        assertEquals(DownloadProgress(fraction = null, percent = null), downloadProgress(512, -1))
    }

    @Test
    fun bytesAreClampedToTheReportedRange() {
        assertEquals(DownloadProgress(fraction = 0f, percent = 0), downloadProgress(-10, 100))
        assertEquals(DownloadProgress(fraction = 1f, percent = 100), downloadProgress(200, 100))
    }

    @Test
    fun largeFilesKeepIncompleteProgressBelowFull() {
        val almost = downloadProgress(Long.MAX_VALUE - 1, Long.MAX_VALUE)
        assertEquals(99, almost.percent)
        assertTrue(almost.fraction != null && almost.fraction < 1f)
    }
}
