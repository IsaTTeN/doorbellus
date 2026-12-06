package io.github.isatten.doorbellus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.isatten.doorbellus.background.callScreenDone
import io.github.isatten.doorbellus.ui.CallScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme

/**
 * The doorbell call, on its own: the only screen allowed over the lock screen (settings
 * hold passwords). Opened by the call notification (full screen when the phone is locked)
 * or by MainActivity when a call arrives while the app is open. Closes when the call is over.
 */
class CallActivity : ComponentActivity() {
    private val app get() = application as DoorBellusApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        handle(intent)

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
                    config = cfg,
                    sipVideoSize = videoSize,
                    onVideoSurface = app.engine::setVideoSurface,
                    onVideoRendered = app.engine::videoRendered,
                    onAnswer = app.engine::answer,
                    onHangUp = app.engine::hangUp,
                    onOpenDoor = { app.engine.sendDtmf(cfg.dtmfCode) },
                    onEndedShown = app.engine::acknowledgeEnded,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** "Answer" on the call notification opens this screen and answers. */
    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_ANSWER) app.engine.answer()
    }

    companion object {
        private const val ACTION_ANSWER = "io.github.isatten.doorbellus.ANSWER"

        fun intent(context: Context, answer: Boolean = false): Intent =
            Intent(context, CallActivity::class.java)
                .setAction(if (answer) ACTION_ANSWER else Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
