package io.github.isatten.doorbellus

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.isatten.doorbellus.background.callScreenDone
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.caller
import io.github.isatten.doorbellus.ui.CallScreen
import io.github.isatten.doorbellus.ui.rememberDoorState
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

    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        if (savedInstanceState == null) handle(intent) // not again when recreated (rotation)
        // Close once the call is over, also when left in the background (the user went
        // elsewhere while it rang): the screen's own state only follows while it is visible.
        lifecycleScope.launch {
            app.engine.call.first(::callScreenDone)
            finish()
        }

        setContent {
            DoorBellusTheme {
                val loaded by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
                val call by app.engine.call.collectAsStateWithLifecycle()
                val videoSize by app.engine.videoSize.collectAsStateWithLifecycle()
                val audio by app.engine.callAudio.collectAsStateWithLifecycle()
                val transfer by app.engine.transfer.collectAsStateWithLifecycle()
                LaunchedEffect(call) { if (callScreenDone(call)) finish() }

                val config = loaded ?: return@DoorBellusTheme
                if (callScreenDone(call)) return@DoorBellusTheme
                // Read from Home Assistant only while the call is answered.
                val doorState by rememberDoorState(
                    server = config.haServer,
                    token = config.haToken,
                    entity = config.doorbellFor(call.caller)?.doorSensor.orEmpty(),
                    active = call is CallState.Active,
                )
                CallScreen(
                    call = call,
                    // The calling doorbell; none for an unknown caller.
                    doorbell = config.doorbellFor(call.caller),
                    sipVideoSize = videoSize,
                    showVideoInfo = config.videoInfo,
                    doorState = doorState,
                    onVideoSurface = app.videoTee::setDisplay,
                    onVideoRendered = app.engine::videoRendered,
                    onAnswer = { call.callId?.let(app.engine::answer) },
                    onHangUp = { call.callId?.let(app.engine::hangUp) },
                    onOpenDoor = {
                        // Only the calling doorbell's own code, never another's.
                        val code = config.doorbellFor(call.caller)?.dtmfCode.orEmpty()
                        val id = call.callId
                        if (id != null && code.isNotBlank()) app.engine.sendDtmf(id, code)
                    },
                    onEndedShown = { call.callId?.let(app.engine::acknowledgeEnded) },
                    audio = audio,
                    onSpeaker = { on -> call.callId?.let { app.engine.setSpeaker(it, on) } },
                    onMute = { muted ->
                        call.callId?.let { app.engine.setMicrophoneMuted(it, muted) }
                    },
                    micMissing = checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                        PackageManager.PERMISSION_GRANTED,
                    transfer = transfer,
                    transferTargets = config.transferTargets,
                    onTransfer = { target ->
                        call.callId?.let {
                            app.engine.startTransfer(it, target.name, target.number)
                        }
                    },
                    onCompleteTransfer = { call.callId?.let(app.engine::completeTransfer) },
                    onCancelTransfer = { call.callId?.let(app.engine::cancelTransfer) },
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
     * "View" (or a tap on the notification) only opens it: the call keeps ringing.
     */
    private fun handle(intent: Intent?) {
        if (intent?.action != ACTION_ANSWER) return
        pendingAnswer = intent.getLongExtra(EXTRA_CALL_ID, -1).takeIf { it >= 0 }
        setIntent(Intent(intent).setAction(Intent.ACTION_VIEW))
    }

    companion object {
        private const val ACTION_ANSWER = "io.github.isatten.doorbellus.ANSWER"
        private const val EXTRA_CALL_ID = "call_id"

        /** The call screen; with [answer], it also answers call [callId]. */
        fun intent(context: Context, callId: Long? = null, answer: Boolean = false): Intent =
            Intent(context, CallActivity::class.java)
                .setAction(if (answer) ACTION_ANSWER else Intent.ACTION_VIEW)
                .apply {
                    if (callId != null) {
                        putExtra(EXTRA_CALL_ID, callId)
                        // Part of the PendingIntent's identity: one per call and action.
                        val action = if (answer) "answer" else "show"
                        data = Uri.parse("doorbellus://call/$callId/$action")
                    }
                }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
