package io.github.isatten.doorbellus.background

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The call the user opened the call screen for from its notification (View), to watch the door. */
internal object ViewedCall {
    val id = MutableStateFlow<Long?>(null)
}

/**
 * Whether one of the app's screens is in front (started), for the service to ring from
 * the app instead of a heads-up over the call screen. Counts started activities: going
 * from one screen to another starts the next before stopping the last, and a screen
 * recreated for a configuration change (rotation) is not counted as leaving.
 */
internal object AppInFront : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private var restarting = 0
    private val _inFront = MutableStateFlow(false)
    val inFront: StateFlow<Boolean> = _inFront.asStateFlow()

    override fun onActivityStarted(activity: Activity) {
        if (restarting > 0) restarting-- else started++
        _inFront.value = started > 0
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity.isChangingConfigurations) restarting++ else started = (started - 1).coerceAtLeast(0)
        _inFront.value = started > 0
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
