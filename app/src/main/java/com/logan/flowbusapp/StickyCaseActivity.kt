package com.logan.flowbusapp

import android.os.Bundle
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.core.replayEvent
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.ActivityStickyCaseBinding
import com.logan.flowbusapp.event.ActivityEvent
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class StickyCaseActivity : AppCompatActivity() {

    private enum class StickyEventSource {
        LIVE,
        REPLAYED
    }

    private var _binding: ActivityStickyCaseBinding? = null
    private val binding get() = _binding!!

    private val state by lazy { eventBus[replayEvent<ActivityEvent>("demo.toolbar")] }
    private val expiry by lazy { eventBus[replayEvent<Long>("demo.expiry", ttl = 10.seconds)] }
    private var awaitingLiveSticky = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityStickyCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_sticky)
        renderInitialState()
        setListeners()
        subscribeStickyEvents()
        binding.btnExpiry.setOnClickListener {
            expiry.tryPublish(SystemClock.elapsedRealtime())
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (expiry.peekLatest() == null) binding.tvExpiry.setText(R.string.expiry_empty)
                expiry.flow().collectLatest { start ->
                    while (expiry.peekLatest() == start) {
                        val remaining = (10_000L - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(1)
                        binding.tvExpiry.text = getString(R.string.expiry_valid, (remaining + 999) / 1000)
                        delay((remaining - 1) % 1000 + 1)
                    }
                    if (expiry.peekLatest() == null) binding.tvExpiry.setText(R.string.expiry_end)
                }
            }
        }
    }

    private fun renderInitialState() {
        binding.tvStickyLatestState.text = getString(R.string.sticky_case_state_waiting)
        binding.tvStickyReplayHint.text = getString(R.string.sticky_case_hint_waiting)
        binding.tvStickyCaseLog.text = getString(R.string.sticky_case_log_waiting)
    }

    private fun subscribeStickyEvents() {
        state.observe(this) { event ->
            val eventSource = if (awaitingLiveSticky) {
                StickyEventSource.LIVE
            } else {
                StickyEventSource.REPLAYED
            }
            awaitingLiveSticky = false
            renderStickyState(message = event.message, eventSource = eventSource)
        }
    }

    private fun setListeners() {
        binding.btnRememberLatestToolbarState.setOnClickListener {
            awaitingLiveSticky = true
            state.tryPublish(ActivityEvent(getString(R.string.sticky_case_toolbar_ready_message)))
        }
        binding.btnRecreateStickyCase.setOnClickListener {
            recreate()
        }
        binding.btnClearLatestToolbarState.setOnClickListener {
            awaitingLiveSticky = false
            state.clearReplay()
            renderInitialState()
        }
    }

    private fun renderStickyState(message: String, eventSource: StickyEventSource) {
        binding.tvStickyLatestState.text = describeToolbarState(message)
        when (eventSource) {
            StickyEventSource.LIVE -> {
                binding.tvStickyReplayHint.text = getString(R.string.sticky_case_hint_live)
                binding.tvStickyCaseLog.text = getString(R.string.sticky_case_log_live)
            }

            StickyEventSource.REPLAYED -> {
                binding.tvStickyReplayHint.text = getString(R.string.sticky_case_hint_replayed)
                binding.tvStickyCaseLog.text = getString(R.string.sticky_case_log_replayed)
            }
        }
    }

    private fun describeToolbarState(message: String): String {
        return if (message == getString(R.string.sticky_case_toolbar_ready_message)) {
            getString(R.string.sticky_case_state_toolbar_ready)
        } else {
            getString(R.string.sticky_case_state_other, message)
        }
    }

    override fun onDestroy() {
        _binding = null
        super.onDestroy()
    }
}
