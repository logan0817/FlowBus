package com.logan.flowbusapp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.logan.flowbus.core.event
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.ActivityScopeCaseBinding
import com.logan.flowbusapp.event.ActivityEvent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ScopeCaseActivity : AppCompatActivity() {

    companion object {
        val hostEvent = event<ActivityEvent>("demo.host")
        const val EVENT_ACTIVITY_TOOLBAR_REFRESH = "activity-toolbar-refresh"
        const val EVENT_FRAGMENT_TO_HOST = "fragment-to-host"
    }

    private var _binding: ActivityScopeCaseBinding? = null
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityScopeCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_scope)
        initView()
        renderInitialState()
        setListeners()
        subscribeScopeEvents()
    }

    private fun initView() {
        if (supportFragmentManager.findFragmentById(R.id.fragmentContainer) == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, ScopeCaseFragment())
                .commitNow()
        }
    }

    private fun renderInitialState() {
        binding.tvHostToolbarState.text = getString(R.string.scope_host_state_waiting)
        binding.tvHostLog.text = getString(R.string.scope_host_log_waiting)
        binding.tvHostScopeHint.text = getString(R.string.scope_host_hint_waiting)
    }

    private fun subscribeScopeEvents() {
        eventBus[hostEvent].observe(this) { event ->
            when (event.message) {
                EVENT_ACTIVITY_TOOLBAR_REFRESH -> renderHostActivityRefresh()
                EVENT_FRAGMENT_TO_HOST -> renderFragmentMessageArrived()
            }
        }
    }

    private fun setListeners() {
        binding.btnNotifyActivityToolbar.setOnClickListener {
            eventBus[hostEvent].tryPublish(ActivityEvent(EVENT_ACTIVITY_TOOLBAR_REFRESH))
        }
    }

    private fun renderHostActivityRefresh() {
        binding.tvHostToolbarState.text = getString(R.string.scope_host_state_toolbar_refreshed)
        binding.tvHostLog.text = withTimestamp(getString(R.string.scope_host_log_activity_refreshed))
        binding.tvHostScopeHint.text = getString(R.string.scope_host_hint_activity_event)
    }

    private fun renderFragmentMessageArrived() {
        binding.tvHostToolbarState.text = getString(R.string.scope_host_state_fragment_message)
        binding.tvHostLog.text = withTimestamp(getString(R.string.scope_host_log_fragment_message))
        binding.tvHostScopeHint.text = getString(R.string.scope_host_hint_fragment_message)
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
