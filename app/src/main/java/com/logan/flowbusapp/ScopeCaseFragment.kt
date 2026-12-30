package com.logan.flowbusapp

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.logan.flowbus.core.event
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.FragmentScopeCaseBinding
import com.logan.flowbusapp.event.ActivityEvent
import com.logan.flowbusapp.event.FragmentEvent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ScopeCaseFragment : Fragment() {

    companion object {
        private val panelEvent = event<FragmentEvent>("demo.panel")
        private const val EVENT_FRAGMENT_PANEL_REFRESH = "fragment-panel-refresh"
    }

    private var _binding: FragmentScopeCaseBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentScopeCaseBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        renderInitialState()
        setListeners()
        subscribeScopeEvents()
    }

    private fun renderInitialState() {
        binding.tvFragmentPanelState.text = getString(R.string.scope_fragment_state_waiting)
        binding.tvFragmentLog.text = getString(R.string.scope_fragment_log_waiting)
        binding.tvFragmentScopeHint.text = getString(R.string.scope_fragment_hint_waiting)
    }

    private fun setListeners() {
        binding.btnRefreshCurrentPanel.setOnClickListener {
            eventBus[panelEvent].tryPublish(FragmentEvent(EVENT_FRAGMENT_PANEL_REFRESH))
        }
        binding.btnSendLocalMessageToHost.setOnClickListener {
            binding.tvFragmentPanelState.text = getString(R.string.scope_fragment_state_message_sent)
            binding.tvFragmentLog.text = withTimestamp(getString(R.string.scope_fragment_log_message_sent))
            binding.tvFragmentScopeHint.text = getString(R.string.scope_fragment_hint_fragment_to_host)
            requireActivity().eventBus[ScopeCaseActivity.hostEvent].tryPublish(ActivityEvent(ScopeCaseActivity.EVENT_FRAGMENT_TO_HOST))
        }
    }

    private fun subscribeScopeEvents() {
        requireActivity().eventBus[ScopeCaseActivity.hostEvent].observe(viewLifecycleOwner) { event ->
            when (event.message) {
                ScopeCaseActivity.EVENT_ACTIVITY_TOOLBAR_REFRESH -> {
                    binding.tvFragmentScopeHint.text =
                        getString(R.string.scope_fragment_hint_activity_event)
                }

                ScopeCaseActivity.EVENT_FRAGMENT_TO_HOST -> {
                    binding.tvFragmentScopeHint.text =
                        getString(R.string.scope_fragment_hint_fragment_to_host)
                }
            }
        }

        eventBus[panelEvent].observe(viewLifecycleOwner) { event ->
            if (event.message != EVENT_FRAGMENT_PANEL_REFRESH) {
                return@observe
            }
            binding.tvFragmentPanelState.text = getString(R.string.scope_fragment_state_refreshed)
            binding.tvFragmentLog.text = withTimestamp(getString(R.string.scope_fragment_log_refreshed))
            binding.tvFragmentScopeHint.text = getString(R.string.scope_fragment_hint_fragment_event)
        }
    }

    private fun withTimestamp(message: String): String {
        return "${getCurrentTime()} $message"
    }

    private fun getCurrentTime(): String {
        return SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Calendar.getInstance().time)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
