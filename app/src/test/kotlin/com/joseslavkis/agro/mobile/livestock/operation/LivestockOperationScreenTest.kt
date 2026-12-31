package com.joseslavkis.agro.mobile.livestock.operation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LivestockOperationScreenTest {
    @Test
    fun everyOperationErrorMapsToADistinctNonZeroMessage() {
        val messages = LivestockOperationError.entries.associateWith { it.messageRes() }
        assertTrue(messages.values.all { it != 0 })
        assertEquals(LivestockOperationError.entries.size, messages.values.distinct().size)
    }
}
