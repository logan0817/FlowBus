package com.logan.flowbusapp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.logan.flowbus.core.event
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.ActivityChannelCaseBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch

class ChannelCaseActivity : AppCompatActivity() {

    private val toastChannel = event<String>("ui.toast", buffer = 1)
    private val navigationChannel = event<String>("ui.navigation", buffer = 16, overflow = BufferOverflow.SUSPEND)
    private val snackbarChannel = event<String>("ui.snackbar")

    private var _binding: ActivityChannelCaseBinding? = null
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityChannelCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_channel)
        renderInitialState()
        setListeners()
        subscribeChannels()
    }

    private fun renderInitialState() {
        binding.tvToastChannelLog.text = getString(R.string.channel_case_toast_waiting)
        binding.tvNavigationChannelLog.text = getString(R.string.channel_case_navigation_waiting)
        binding.tvSnackbarChannelLog.text = getString(R.string.channel_case_snackbar_waiting)
    }

    private fun setListeners() {
        binding.btnSendToastCommand.setOnClickListener {
            eventBus[toastChannel].tryPublish(getString(R.string.channel_case_toast_payload))
        }
        binding.btnSendNavigationCommand.setOnClickListener {
            lifecycleScope.launch {
                eventBus[navigationChannel].emit(getString(R.string.channel_case_navigation_payload))
            }
        }
        binding.btnSendSnackbarCommand.setOnClickListener {
            eventBus[snackbarChannel].tryPublish(getString(R.string.channel_case_snackbar_payload))
        }
    }

    private fun subscribeChannels() {
        eventBus[toastChannel].observe(this) {
            binding.tvToastChannelLog.text = withTimestamp(getString(R.string.channel_case_toast_result))
        }
        eventBus[navigationChannel].observe(this) {
            binding.tvNavigationChannelLog.text = withTimestamp(getString(R.string.channel_case_navigation_result))
        }
        eventBus[snackbarChannel].observe(this) {
            binding.tvSnackbarChannelLog.text = withTimestamp(getString(R.string.channel_case_snackbar_result))
        }
    }

    private fun withTimestamp(message: String): String {
        return "${getCurrentTime()} $message"
    }

    private fun getCurrentTime(): String {
        return SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Calendar.getInstance().time)
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }
}
