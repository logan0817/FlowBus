package com.logan.flowbusapp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.event
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.ActivityGlobalCaseBinding
import com.logan.flowbusapp.event.GlobalEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

class GlobalCaseActivity : AppCompatActivity() {
    private val login = FlowBus.global[event<GlobalEvent>("auth.login")]
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityGlobalCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_global)
        with(binding) {
            tvGlobalCaseResult.setText(R.string.global_case_result_waiting)
            tvGlobalCaseSource.setText(R.string.global_case_source_waiting)
            tvGlobalCaseSendTrace.setText(R.string.global_case_send_trace_waiting)
            tvGlobalCaseReceiveTrace.setText(R.string.global_case_receive_trace_waiting)
            tvInboxTrace.setText(R.string.inbox_wait)
            btnSendGlobalRefresh.isEnabled = false

            // 一次点击对应一个事件实例。连续点击时只呈现最近一次发送的两份回执。
            var latest: GlobalEvent? = null
            var profileUpdated = false
            var inboxUpdated = false
            fun updateStatus() {
                if (profileUpdated && inboxUpdated) tvGlobalCaseResult.setText(R.string.global_case_result_done)
            }
            val profile = login.asSource().observe(this@GlobalCaseActivity) { event ->
                if (event !== latest) return@observe
                tvGlobalCaseReceiveTrace.text = timestamp(getString(R.string.global_case_receive_trace_done))
                profileUpdated = true
                updateStatus()
            }
            val inbox = login.asSource().observe(this@GlobalCaseActivity) { event ->
                if (event !== latest) return@observe
                tvInboxTrace.text = timestamp(getString(R.string.inbox_done))
                inboxUpdated = true
                updateStatus()
            }
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    awaitAllSubscribed(profile, inbox)
                    btnSendGlobalRefresh.isEnabled = true
                    try {
                        awaitCancellation()
                    } finally {
                        btnSendGlobalRefresh.isEnabled = false
                    }
                }
            }
            btnSendGlobalRefresh.setOnClickListener {
                val source = getString(R.string.global_case_trigger_source)
                val event = GlobalEvent(source)
                latest = event
                profileUpdated = false
                inboxUpdated = false
                tvGlobalCaseResult.setText(R.string.global_case_result_sending)
                tvGlobalCaseSource.text = getString(R.string.global_case_source_value, source)
                tvGlobalCaseSendTrace.text = timestamp(getString(R.string.global_case_send_trace_done, source))
                tvGlobalCaseReceiveTrace.setText(R.string.global_case_receive_trace_waiting)
                tvInboxTrace.setText(R.string.inbox_wait)
                if (!login.tryPublish(event).accepted) {
                    tvGlobalCaseResult.setText(R.string.live_reject)
                    tvGlobalCaseSendTrace.setText(R.string.live_reject)
                }
            }
        }
    }

    private fun timestamp(message: String) = "${clock.format(Date())}  $message"
}
