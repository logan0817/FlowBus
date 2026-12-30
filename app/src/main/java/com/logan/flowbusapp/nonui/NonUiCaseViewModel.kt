package com.logan.flowbusapp.nonui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.observe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NonUiCaseViewModel : ViewModel() {
    private val session = FlowBus().openScope("sync", closeWhen = viewModelScope)
    private val state = MutableStateFlow(SyncState())
    internal val uiState = state.asStateFlow()
    private var startedAt = 0L

    init {
        val results = session[progress].observe(viewModelScope) { log ->
            state.value = state.value.append(log, SystemClock.elapsedRealtime() - startedAt)
        }
        val repository = SyncRepository(session).start(viewModelScope)
        val worker = SyncWorker(session).start(viewModelScope)
        viewModelScope.launch {
            awaitAllSubscribed(results, repository, worker)
            state.value = SyncState(ready = true)
        }
    }

    fun startSyncCase() {
        val current = state.value
        if (!current.ready || current.running) return
        val id = current.requestId + 1
        startedAt = SystemClock.elapsedRealtime()
        state.value = SyncState(ready = true, requestId = id)
        viewModelScope.launch {
            session[command].emit(id)
            session[progress].emit(ViewModelSyncLog(session.scopeName, id, Thread.currentThread().name))
        }
    }
}
