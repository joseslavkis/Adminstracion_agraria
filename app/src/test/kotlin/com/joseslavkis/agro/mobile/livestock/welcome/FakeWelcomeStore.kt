package com.joseslavkis.agro.mobile.livestock.welcome

import com.joseslavkis.agro.mobile.livestock.LivestockWelcomePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

internal class FakeWelcomeStore(
    var result: Boolean = true,
    var gate: CompletableDeferred<Unit>? = null,
) : LivestockWelcomePreferences {
    private var persisted = false
    var calls = 0
        private set
    var cancelled = false
        private set

    override fun isAcknowledged(): Boolean = persisted

    override suspend fun acknowledge(): Boolean {
        calls++
        gate?.let { pending ->
            try {
                pending.await()
            } catch (cancellation: CancellationException) {
                cancelled = true
                throw cancellation
            }
        }
        if (result) persisted = true
        return result
    }
}
