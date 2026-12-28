package com.joseslavkis.agro.mobile.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val NOTIFICATION_PERMISSION_PREFERENCES = "notifications"
private const val KEY_PERMISSION_REQUESTED = "permissionRequested"

class NotificationPermissionManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val preferences =
        appContext.getSharedPreferences(NOTIFICATION_PERMISSION_PREFERENCES, Context.MODE_PRIVATE)
    private val _requested = MutableStateFlow(preferences.getBoolean(KEY_PERMISSION_REQUESTED, false))
    val requested: StateFlow<Boolean> = _requested.asStateFlow()

    fun isGranted(): Boolean {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        return appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("ApplySharedPref") // The one-time request decision must survive process death.
    fun markRequested() {
        _requested.value = true
        // If commit() returns false the disk write failed; the in-memory update still prevents
        // duplicate prompts in this process, and after process death the request may be offered again.
        preferences.edit().putBoolean(KEY_PERMISSION_REQUESTED, true).commit()
    }
}
