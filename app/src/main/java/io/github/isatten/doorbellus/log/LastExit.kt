package io.github.isatten.doorbellus.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import io.github.isatten.doorbellus.TAG

/**
 * Writes to the log why the previous process of the app ended (Android 11+), so a phone
 * that stopped listening tells us whether the system, the user or a crash closed it.
 * The newest record is always the previous process: this one has not ended yet.
 */
internal fun logLastExit(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val info = runCatching {
        context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 1)
            .firstOrNull()
    }.getOrNull() ?: return
    val ago = (System.currentTimeMillis() - info.timestamp) / 1000
    Log.i(
        TAG,
        "Previous run ended ${ago}s ago: ${exitReasonName(info.reason)}" +
            (info.description?.let { " ($it)" } ?: "") +
            ", importance ${info.importance}",
    )
}

/** Names of ApplicationExitInfo.REASON_* values. */
internal fun exitReasonName(reason: Int): String = when (reason) {
    ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
    ApplicationExitInfo.REASON_SIGNALED -> "signaled"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
    ApplicationExitInfo.REASON_CRASH -> "crash"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
    ApplicationExitInfo.REASON_ANR -> "anr"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization_failure"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested"
    ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
    ApplicationExitInfo.REASON_OTHER -> "other"
    ApplicationExitInfo.REASON_FREEZER -> "freezer"
    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "package_state_change"
    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "package_updated"
    else -> "unknown ($reason)"
}
