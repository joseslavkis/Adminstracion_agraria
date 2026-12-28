package com.joseslavkis.agro.mobile.notifications

import android.app.Activity
import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.WeakHashMap

/**
 * Tracks whether any activity of this single-process app is started.
 *
 * A configuration change keeps the old activity in the active set until it is destroyed and the
 * recreated activity starts, so recreation never looks like the app moving to the background.
 */
class ForegroundTracker(
    application: Application,
) {
    private val lock = Any()
    private val activeActivities: MutableSet<Activity> =
        Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    private val _isForeground = MutableStateFlow(false)
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    private val callbacks =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                synchronized(lock) {
                    activeActivities.add(activity)
                    _isForeground.value = true
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity.isChangingConfigurations) return
                synchronized(lock) {
                    activeActivities.remove(activity)
                    if (activeActivities.isEmpty()) _isForeground.value = false
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                synchronized(lock) {
                    activeActivities.remove(activity)
                    if (!activity.isChangingConfigurations && activeActivities.isEmpty()) {
                        _isForeground.value = false
                    }
                }
            }

            override fun onActivityCreated(
                activity: Activity,
                savedInstanceState: android.os.Bundle?,
            ): Unit = Unit

            override fun onActivityResumed(activity: Activity): Unit = Unit

            override fun onActivityPaused(activity: Activity): Unit = Unit

            override fun onActivitySaveInstanceState(
                activity: Activity,
                outState: android.os.Bundle,
            ): Unit = Unit
        }

    init {
        application.registerActivityLifecycleCallbacks(callbacks)
    }
}
