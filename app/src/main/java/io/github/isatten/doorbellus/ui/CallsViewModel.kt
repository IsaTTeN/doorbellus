package io.github.isatten.doorbellus.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The call history screen: the calls, and what the user does to them. A delete, a Keep or a
 * clear runs in the ViewModel's scope, so it is finished even if the screen closes meanwhile.
 */
internal class CallsViewModel(private val history: CallHistory) : ViewModel() {
    /** Newest first. */
    val records: StateFlow<List<CallRecord>> = history.records

    fun photoFile(name: String): File = history.photoFile(name)

    fun delete(id: Long) {
        viewModelScope.launch { history.delete(id) }
    }

    fun setPinned(id: Long, pinned: Boolean) {
        viewModelScope.launch { history.setPinned(id, pinned) }
    }

    /** Deletes every call but the kept ones. */
    fun clear() {
        viewModelScope.launch { history.clear() }
    }
}
