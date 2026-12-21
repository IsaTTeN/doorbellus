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
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.isatten.doorbellus.background.callScreenDone
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.ui.CallScreen
import io.github.isatten.doorbellus.ui.CallViewModel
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

    private val model by viewModels<CallViewModel> {
        viewModelFactory { initializer { CallViewModel(app.settings.config, app.engine) } }
    }

    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        if (savedInstanceState == null) handle(intent) // not again when recreated (rotation)
        // Close once the call is over, also when left in the background (the user went
        // elsewhere while it rang): what the screen shows only follows while it is visible.
        lifecycleScope.launch {
            app.engine.call.first(::callScreenDone)
            finish()
        }

        setContent {
            DoorBellusTheme {
                val ui by model.ui.collectAsStateWithLifecycle()
                val shown = ui ?: return@DoorBellusTheme
                // Anew for each call: nothing held or drawn in one passes to the next, also
                // when one replaced the other with the screen hidden.
                key(shown.call.callId) {
                    CallScreen(
                        ui = shown,
                        actions = model,
                        onVideoSurface = app.videoTee::setDisplay,
                        micMissing = checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                            PackageManager.PERMISSION_GRANTED,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        model.onVisible() // answers now, if Answer was tapped on the notification
    }

    /**
     * "Answer" on the call notification opens this screen and answers that call (once).
     * "View" (or a tap on the notification) only opens it: the call keeps ringing.
     */
    private fun handle(intent: Intent?) {
        if (intent?.action != ACTION_ANSWER) return
        intent.getLongExtra(EXTRA_CALL_ID, -1).takeIf { it >= 0 }?.let(model::answerOnceVisible)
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
