package com.logan.flowbusapp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusConfig
import com.logan.flowbus.core.FlowBusDiagnosticEvent
import com.logan.flowbus.core.FlowBusDiagnosticRegistration
import com.logan.flowbus.core.FlowBusErrorHandler
import com.logan.flowbus.core.FlowBusLogger
import com.logan.flowbus.core.signal
import com.logan.flowbusapp.databinding.ActivityDiagnosticsCaseBinding
import java.util.ArrayDeque
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch

/** 用页面独占的两个来源复现排障场景，不修改应用其他示例的全局配置。 */
class DiagnosticsCaseActivity : AppCompatActivity() {
    private val config = FlowBusConfig(
        normalBufferCapacity = 0,
        overflowPolicy = BufferOverflow.SUSPEND,
        logger = FlowBusLogger.None,
        errorHandler = FlowBusErrorHandler.Ignore
    )
    private val source = FlowBus(config)
    private val otherSource = FlowBus(config)
    private val channel = signal("diagnostics.command")
    private val offlineChannel = signal("diagnostics.offline")
    private data class Record(val route: String, val details: String, val issue: Boolean)
    private val records = ArrayDeque<Record>()
    private var registrations = emptyList<FlowBusDiagnosticRegistration>()
    private var _binding: ActivityDiagnosticsCaseBinding? = null
    private val binding get() = requireNotNull(_binding)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityDiagnosticsCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_diagnostics)
        registrations = listOf(
            source.observeDiagnostics { event -> appendRecord("A", event) },
            otherSource.observeDiagnostics { event -> appendRecord("B", event) }
        )
        binding.onlyIssues.setOnCheckedChangeListener { _, _ -> renderRecords() }
        binding.showDetails.setOnCheckedChangeListener { _, _ -> renderRecords() }
        binding.btnClearLog.setOnClickListener {
            records.clear()
            binding.tvDiagnosticsLog.text = ""
            binding.tvOutcome.setText(R.string.diag_prompt)
        }
        setReady(false)
        binding.btnDiagnosticsNoSubscriber.setOnClickListener { source[offlineChannel].tryPublish() }
        binding.btnDiagnosticsWrongSource.setOnClickListener { otherSource[channel].tryPublish() }
        binding.btnDiagnosticsRejected.setOnClickListener { source[channel].tryPublish() }
        binding.btnDiagnosticsCallback.setOnClickListener {
            lifecycleScope.launch { source[channel].emit() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    source[channel].collect(onSubscribed = { setReady(true) }) {
                        throw IllegalStateException()
                    }
                } finally {
                    setReady(false)
                }
            }
        }
    }

    private fun setReady(ready: Boolean) {
        val currentBinding = _binding ?: return
        currentBinding.btnDiagnosticsWrongSource.isEnabled = ready
        currentBinding.btnDiagnosticsRejected.isEnabled = ready
        currentBinding.btnDiagnosticsCallback.isEnabled = ready
        val stream = source[channel]
        stream.diagnosticChannel()?.let { route ->
            currentBinding.tvRoute.text = getString(
                R.string.diag_route, route.busId, route.storeId, route.flowId,
                stream.inspect()?.normalSubscriptionCount ?: 0
            )
        }
        currentBinding.tvDiagnosticsState.setText(
            if (ready) R.string.diagnostics_case_ready else R.string.diagnostics_case_inactive
        )
    }

    private fun appendRecord(label: String, event: FlowBusDiagnosticEvent) {
        val channel = event.channel
        val details = when (event) {
            is FlowBusDiagnosticEvent.Published ->
                "${event.mode}: ${event.result.outcome}, subscribers=${event.result.subscriptionCount}"
            is FlowBusDiagnosticEvent.SubscriptionStarted -> "SubscriptionStarted #${event.subscriptionId}"
            is FlowBusDiagnosticEvent.SubscriptionEnded ->
                "SubscriptionEnded #${event.subscriptionId}: ${event.reason}"
            is FlowBusDiagnosticEvent.Failure ->
                "Failure #${event.subscriptionId}: ${event.phase}, ${event.exceptionType}"
            is FlowBusDiagnosticEvent.EmitCancelled -> "EmitCancelled"
            is FlowBusDiagnosticEvent.EmitFailed -> "EmitFailed: ${event.exceptionType}"
        }
        // 仅保存有界文本元数据，不保留事件、owner 或 Throwable；所有列表/UI 更新回到主线程。
        val route = "$label bus=${channel.busId}, flow=${channel.flowId}, ${channel.eventName}"
        val outcome = when {
            event is FlowBusDiagnosticEvent.Failure -> getString(R.string.diag_fail)
            event !is FlowBusDiagnosticEvent.Published -> null
            label == "B" -> getString(R.string.diag_wrong, channel.busId)
            !event.result.accepted -> getString(R.string.diag_full)
            event.result.subscriptionCount == 0 -> getString(R.string.diag_offline)
            else -> null
        }
        runOnUiThread {
            val currentBinding = _binding ?: return@runOnUiThread
            if (outcome != null) currentBinding.tvOutcome.text = outcome
            if (records.size == 40) records.removeLast()
            val issue = outcome != null || event is FlowBusDiagnosticEvent.EmitFailed ||
                event is FlowBusDiagnosticEvent.EmitCancelled
            records.addFirst(Record(route, details, issue))
            renderRecords()
        }
    }

    private fun renderRecords() {
        val issuesOnly = binding.onlyIssues.isChecked
        val showRoute = binding.showDetails.isChecked
        binding.tvDiagnosticsLog.text = records.asSequence()
            .filter { !issuesOnly || it.issue }
            .joinToString("\n\n") { if (showRoute) "${it.route}\n${it.details}" else it.details }
    }

    override fun onDestroy() {
        registrations.forEach { it.close() }
        registrations = emptyList()
        _binding = null
        records.clear()
        super.onDestroy()
    }
}
