package com.logan.flowbusapp

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.core.signal
import com.logan.flowbus.eventBus
import com.logan.flowbusapp.databinding.ActivityMainBinding
import com.logan.flowbusapp.login.LoginActivity
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private var _binding: ActivityMainBinding? = null
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityMainBinding.inflate(layoutInflater)
        showDemo(binding.root)
        setListeners()
        showSignalExample()
    }

    private fun showSignalExample() {
        val refresh = eventBus[signal("demo.home.refresh")]
        var received = 0
        fun render() {
            binding.signal.tvSignalCount.text = getString(R.string.live_ready, received)
        }
        binding.signal.btnSignal.setOnClickListener {
            if (!refresh.tryPublish().accepted) binding.signal.tvSignalCount.setText(R.string.live_reject)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    refresh.asSource().collect(onSubscribed = {
                        render()
                        binding.signal.btnSignal.isEnabled = true
                    }) {
                        received++
                        render()
                        if (binding.signal.btnSignal.isInTouchMode) {
                            binding.signal.routes.alpha = 0.55f
                            binding.signal.routes.animate().alpha(1f).setDuration(200)
                                .setInterpolator(android.view.animation.PathInterpolator(0.23f, 1f, 0.32f, 1f))
                                .start()
                        }
                    }
                } finally {
                    _binding?.signal?.btnSignal?.isEnabled = false
                }
            }
        }
    }

    private fun setListeners() {
        binding.examples.btnOpenLogin.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        binding.examples.btnOpenGlobalCase.setOnClickListener {
            startActivity(Intent(this, GlobalCaseActivity::class.java))
        }
        binding.examples.btnOpenScopeCase.setOnClickListener {
            startActivity(Intent(this, ScopeCaseActivity::class.java))
        }
        binding.examples.btnOpenStickyCase.setOnClickListener {
            startActivity(Intent(this, StickyCaseActivity::class.java))
        }
        binding.examples.btnOpenChannelCase.setOnClickListener {
            startActivity(Intent(this, ChannelCaseActivity::class.java))
        }
        binding.examples.btnOpenSession.setOnClickListener {
            startActivity(Intent(this, SessionCaseActivity::class.java))
        }
        binding.examples.btnOpenNonUiCase.setOnClickListener {
            startActivity(Intent(this, NonUiCaseActivity::class.java))
        }
        binding.tools.btnOpenDiagnosticsCase.setOnClickListener {
            startActivity(Intent(this, DiagnosticsCaseActivity::class.java))
        }
        binding.tools.btnOpenDecisionGuide.setOnClickListener {
            startActivity(Intent(this, DecisionGuideActivity::class.java))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }
}
