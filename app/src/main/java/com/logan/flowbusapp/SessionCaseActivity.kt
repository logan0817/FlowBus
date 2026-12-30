package com.logan.flowbusapp

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.SignalStream
import com.logan.flowbus.core.signal
import com.logan.flowbusapp.databinding.ActivitySessionCaseBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private val newMessage = signal("chat.message")

internal class Room(private val bus: FlowBus, private val name: String, private val owner: CoroutineScope) {
    enum class Phase { OPENING, OPEN, CLOSING, CLOSED }
    data class State(val phase: Phase, val count: Int = 0)

    private val state = MutableStateFlow(State(Phase.CLOSED))
    val uiState = state.asStateFlow()
    private var messages: SignalStream? = null
    private var listener = joinRoom()

    // 每次加入只创建一个收集任务。离开会话或 ViewModel 结束都会走同一个清理路径。
    private fun joinRoom() = owner.launch {
        state.value = State(Phase.OPENING)
        val session = bus.openScope(name)
        try {
            val stream = session[newMessage]
            stream.collect(onSubscribed = {
                messages = stream
                state.value = State(Phase.OPEN)
            }) {
                state.value = state.value.copy(count = state.value.count + 1)
            }
        } finally {
            messages = null
            session.close()
            state.value = State(Phase.CLOSED)
        }
    }

    fun send() {
        if (state.value.phase == Phase.OPEN) messages?.tryPublish()
    }

    fun toggle() {
        when (state.value.phase) {
            Phase.OPEN -> {
                state.value = State(Phase.CLOSING)
                listener.cancel()
            }
            Phase.CLOSED -> listener = joinRoom()
            else -> Unit
        }
    }
}

class SessionCaseViewModel : ViewModel() {
    private val bus = FlowBus()
    internal val a = Room(bus, "room.A", viewModelScope)
    internal val b = Room(bus, "room.B", viewModelScope)
}

class SessionCaseActivity : AppCompatActivity() {
    private val rooms by viewModels<SessionCaseViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivitySessionCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_session)
        with(binding) {
            bind(rooms.a, roomCountA, sendA, toggleA)
            bind(rooms.b, roomCountB, sendB, toggleB)
        }
    }

    private fun bind(room: Room, count: TextView, send: Button, toggle: Button) {
        send.setOnClickListener { room.send() }
        toggle.setOnClickListener { room.toggle() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                room.uiState.collect { state ->
                    val open = state.phase == Room.Phase.OPEN
                    val closed = state.phase == Room.Phase.CLOSED
                    send.isEnabled = open
                    send.alpha = if (open) 1f else 0.45f
                    toggle.isEnabled = open || closed
                    toggle.setText(if (closed) R.string.room_open else R.string.room_close)
                    count.text = when (state.phase) {
                        Room.Phase.OPEN -> getString(R.string.room_received, state.count)
                        Room.Phase.CLOSED -> getString(R.string.room_closed)
                        Room.Phase.OPENING -> getString(R.string.live_wait)
                        Room.Phase.CLOSING -> getString(R.string.room_closing)
                    }
                }
            }
        }
    }
}
