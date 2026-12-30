package com.logan.flowbusapp

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatTextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.compose.FlowBusEffect
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.signal
import com.logan.flowbus.observe
import com.logan.flowbusapp.databinding.ActivityDecisionGuideBinding
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DecisionGuideActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityDecisionGuideBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_guide)
        val composeReady = MutableStateFlow(false)
        val refresh = FlowBus.global[signal("home.refresh")]
        var kotlinCount = 0
        var javaCount = 0
        binding.kotlinCount.text = count(R.string.guide_kotlin, 0)
        binding.javaCount.text = count(R.string.guide_java, 0)
        val kotlin = refresh.observe(this) {
            binding.kotlinCount.text = count(R.string.guide_kotlin, ++kotlinCount)
        }
        val java = JavaRefreshListener.attach(this) {
            binding.javaCount.text = count(R.string.guide_java, ++javaCount)
        }
        binding.composeCounter.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                var received by remember { mutableIntStateOf(0) }
                FlowBusEffect(refresh.asSource(), onSubscribed = { composeReady.value = true }) { received++ }
                // 使用同一套 View 字体和颜色，计数与订阅归组合管理。
                AndroidView(factory = { context ->
                    AppCompatTextView(context).apply {
                        id = R.id.composeCount
                        setTextAppearance(context, R.style.DemoText_Result)
                    }
                }, update = { it.text = count(R.string.guide_compose, received) })
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                awaitAllSubscribed(kotlin, java)
                composeReady.first { it }
                binding.guideReady.setText(R.string.guide_ready)
                binding.notifyAllListeners.isEnabled = true
                try {
                    awaitCancellation()
                } finally {
                    composeReady.value = false
                    binding.notifyAllListeners.isEnabled = false
                    binding.guideReady.setText(R.string.live_wait)
                }
            }
        }
        binding.notifyAllListeners.setOnClickListener {
            if (!refresh.tryPublish().accepted) binding.guideReady.setText(R.string.live_reject)
        }
        binding.copyKotlin.copyCode(R.string.guide_kotlin, R.string.demo_code_kotlin)
        binding.copyJava.copyCode(R.string.guide_java, R.string.demo_code_java)
        binding.copyCompose.copyCode(R.string.guide_compose, R.string.demo_code_compose)
    }

    private fun count(label: Int, value: Int) = getString(R.string.guide_count, getString(label), value)

    private fun Button.copyCode(language: Int, snippet: Int) {
        text = getString(R.string.copy_code, getString(language))
        setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(text, getString(snippet)))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.code_copied, Toast.LENGTH_SHORT).show()
        }
    }
}
