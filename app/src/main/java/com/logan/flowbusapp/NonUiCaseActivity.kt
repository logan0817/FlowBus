package com.logan.flowbusapp

import android.os.Bundle
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbusapp.databinding.ActivityNonUiCaseBinding
import com.logan.flowbusapp.nonui.NonUiCaseViewModel
import com.logan.flowbusapp.nonui.Receipt
import com.logan.flowbusapp.nonui.RepositorySyncLog
import com.logan.flowbusapp.nonui.SyncState
import com.logan.flowbusapp.nonui.ViewModelSyncLog
import com.logan.flowbusapp.nonui.WorkerSyncLog
import kotlinx.coroutines.launch

class NonUiCaseActivity : AppCompatActivity() {
    private val viewModel by viewModels<NonUiCaseViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityNonUiCaseBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_nonui)
        binding.btnStartSyncFlow.setOnClickListener { viewModel.startSyncCase() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { binding.render(it) }
            }
        }
    }

    private fun ActivityNonUiCaseBinding.render(state: SyncState) {
        btnStartSyncFlow.isEnabled = state.ready && !state.running
        btnStartSyncFlow.alpha = if (btnStartSyncFlow.isEnabled) 1f else 0.55f
        tvUiResult.setText(when {
            !state.ready -> R.string.live_wait
            state.complete -> R.string.non_ui_case_ui_result_done
            state.running -> R.string.non_ui_case_ui_result_running
            else -> R.string.non_ui_case_ui_result_ready
        })
        tvRequest.text = if (state.requestId == 0L) getString(R.string.non_ui_case_ui_result_title)
            else getString(R.string.sync_request, state.requestId)

        fun TextView.step(receipt: Receipt?, waiting: Int, done: Int) {
            text = if (receipt == null) getString(waiting) else
                getString(R.string.sync_receipt, getString(done), receipt.elapsedMs, receipt.log.message)
            setTextColor(ContextCompat.getColor(context,
                if (receipt == null) R.color.demo_body else R.color.demo_accent))
        }
        val events = state.receipts
        tvViewModelLog.step(events.firstOrNull { it.log is ViewModelSyncLog },
            R.string.non_ui_case_view_model_waiting, R.string.non_ui_case_view_model_result)
        tvRepositoryLog.step(events.firstOrNull { it.log is RepositorySyncLog },
            R.string.non_ui_case_repository_waiting, R.string.non_ui_case_repository_result)
        tvWorkerLog.step(events.firstOrNull { it.log is WorkerSyncLog },
            R.string.non_ui_case_worker_waiting, R.string.non_ui_case_worker_result)
        // 按实际回执顺序显示，不假设 Repository 一定比 Worker 快。
        val workerFirst = events.firstOrNull { it.log !is ViewModelSyncLog }?.log is WorkerSyncLog
        val first = if (workerFirst) cardWorkerLog else cardRepositoryLog
        if (timeline.getChildAt(1) !== first) {
            timeline.removeView(first)
            timeline.addView(first, 1)
        }
    }
}
