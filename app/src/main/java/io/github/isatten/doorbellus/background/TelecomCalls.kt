package io.github.isatten.doorbellus.background

import android.content.Context
import android.util.Log
import io.github.isatten.doorbellus.sip.SipEngine

/**
 * Tells Android about each doorbell call (Telecom, self-managed, through core-telecom), as
 * Linphone does with its ConnectionService. Android then knows a call is going on: a phone
 * call arriving at the same time, Bluetooth headsets and watches (answer / hang up) and the
 * phoneCall foreground service type all work with it.
 *
 * The engine stays the only source of truth: this mirrors its call state into Telecom, and
 * turns Telecom's requests (answer, hang up) into engine calls. If Telecom is not
 * available, calls simply work without it.
 */
internal class TelecomCalls(private val context: Context, private val engine: SipEngine) {
    /**
     * Runs until cancelled (the service stops).
     *
     * STUB(step 5): CallsManager.registerAppWithTelecom(video), then for each live call
     * (by id, one at a time) addCall(); onAnswer/onDisconnect/onSetInactive -> engine with
     * the call id; answer() in Telecom when the engine goes Active; disconnect() with
     * telecomDisconnectCause() when it ends.
     */
    suspend fun run() {
        Log.i("DoorBellus", "STUB: TelecomCalls.run")
    }
}
