package io.github.isatten.doorbellus

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.isatten.doorbellus.background.ViewedCall
import io.github.isatten.doorbellus.background.callScreenDone
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.caller
import io.github.isatten.doorbellus.ui.CallScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The doorbell call, on its own: the only screen allowed over the lock screen (settings
 * hold passwords). Opened by the call notification (full screen when the phone is locked)
 * or by MainActivity when a call arrives while the app is open. Closes when the call is over.
 */
class CallActivity : ComponentActivity() {
    private val app get() = application as DoorBellusApp

    /** Answer tapped on the notification: done in onResume, once this screen is visible. */
    private var pendingAnswer: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        if (savedInstanceState == null) handle(intent) // not again when recreated (rotation)
        // Close once the call is over, also when left in the background (the user went
        // elsewhere while it rang): the screen's own state only follows while it is visible.
        lifecycleScope.launch { app.engine.call.first(::callScreenDone); finish() }

        setContent {
            DoorBellusTheme {
                val config by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
                val call by app.engine.call.collectAsStateWithLifecycle()
                val videoSize by app.engine.videoSize.collectAsStateWithLifecycle()
                LaunchedEffect(call) { if (callScreenDone(call)) finish() }

                val cfg = config ?: return@DoorBellusTheme
                if (callScreenDone(call)) return@DoorBellusTheme
                CallScreen(
                    call = call,
                    // The calling doorbell (#17); none for an unknown caller.
                    doorbell = cfg.doorbellFor(call.caller),
                    sipVideoSize = videoSize,
                    onVideoSurface = app.engine::setVideoSurface,
                    onVideoRendered = app.engine::videoRendered,
                    onAnswer = { call.callId?.let(app.engine::answer) },
                    onHangUp = { call.callId?.let(app.engine::hangUp) },
                    onOpenDoor = {
                        // Only the calling doorbell's own code, never another's.
                        val code = cfg.doorbellFor(call.caller)?.dtmfCode.orEmpty()
                        val id = call.callId
                        if (id != null && code.isNotBlank()) app.engine.sendDtmf(id, code)
                    },
                    onEndedShown = { call.callId?.let(app.engine::acknowledgeEnded) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // Answer only now: visible, the app may use the microphone (Android 17 silences a
        // call answered from the background, e.g. right after a restart).
        pendingAnswer?.let(app.engine::answer) // ignored if that call is over
        pendingAnswer = null
    }

    /**
     * "Answer" on the call notification opens this screen and answers that call (once).
     * "View" (or a tap on the notification) opens it to watch the door: the notification
     * keeps ringing under it (#39).
     */
    private fun handle(intent: Intent?) {
        // Opened from the notification (View, or Answer): the notification keeps ringing.
        if (intent?.getBooleanExtra(EXTRA_VIEWED, false) == true || intent?.action == ACTION_ANSWER) {
            // Only for the call still ringing: a stale notification must not mark the next one.
            val id = intent.getLongExtra(EXTRA_CALL_ID, -1)
            if (id >= 0 && id == app.engine.call.value.callId) ViewedCall.id.value = id
        }
        if (intent?.action != ACTION_ANSWER) return
        pendingAnswer = intent.getLongExtra(EXTRA_CALL_ID, -1).takeIf { it >= 0 }
        setIntent(Intent(intent).setAction(Intent.ACTION_VIEW))
    }

    companion object {
        private const val ACTION_ANSWER = "io.github.isatten.doorbellus.ANSWER"
        private const val EXTRA_CALL_ID = "call_id"
        private const val EXTRA_VIEWED = "viewed"

        /**
         * The call screen; with [answer], it also answers call [callId]; [viewed]: the user
         * opened it from the call notification, to watch the door.
         */
        fun intent(context: Context, callId: Long? = null, answer: Boolean = false, viewed: Boolean = false): Intent =
            Intent(context, CallActivity::class.java)
                .setAction(if (answer) ACTION_ANSWER else Intent.ACTION_VIEW)
                .apply {
                    if (callId != null) {
                        putExtra(EXTRA_CALL_ID, callId)
                        putExtra(EXTRA_VIEWED, viewed)
                        // Part of the PendingIntent's identity: one per call and action.
                        val action = if (answer) "answer" else if (viewed) "view" else "show"
                        data = Uri.parse("doorbellus://call/$callId/$action")
                    }
                }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
