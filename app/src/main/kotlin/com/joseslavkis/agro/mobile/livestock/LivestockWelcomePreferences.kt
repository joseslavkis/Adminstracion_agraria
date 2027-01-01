package com.joseslavkis.agro.mobile.livestock

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface LivestockWelcomePreferences {
    fun isAcknowledged(): Boolean

    suspend fun acknowledge(): Boolean
}

internal class SharedPreferencesLivestockWelcomeStore(
    context: Context,
) : LivestockWelcomePreferences {
    private val preferences =
        context.applicationContext.getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE)

    override fun isAcknowledged(): Boolean = preferences.getBoolean(LIVESTOCK_WELCOME_KEY, false)

    @SuppressLint("ApplySharedPref") // The acknowledgement must be durable before leaving the welcome.
    override suspend fun acknowledge(): Boolean =
        withContext(Dispatchers.IO) {
            preferences.edit().putBoolean(LIVESTOCK_WELCOME_KEY, true).commit()
        }

    private companion object {
        const val DISCOVERY_PREFERENCES = "feature_discovery"
        const val LIVESTOCK_WELCOME_KEY = "livestock_bovine_v1"
    }
}

internal fun shouldShowLivestockWelcome(
    acknowledged: Boolean?,
    isHomeRoute: Boolean,
    priorityNoticeVisible: Boolean,
    startupBlocked: Boolean = false,
): Boolean =
    when {
        acknowledged != false -> false
        !isHomeRoute -> false
        priorityNoticeVisible -> false
        startupBlocked -> false
        else -> true
    }
