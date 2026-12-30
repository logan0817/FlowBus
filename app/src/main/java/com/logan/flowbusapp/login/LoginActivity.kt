package com.logan.flowbusapp.login

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbusapp.R
import com.logan.flowbusapp.databinding.ActivityLoginBinding
import com.logan.flowbusapp.login.event.LoginComponent
import com.logan.flowbusapp.login.event.LoginStage
import com.logan.flowbusapp.login.event.LoginState
import com.logan.flowbusapp.showDemo
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {
    private val component by viewModels<LoginComponent>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityLoginBinding.inflate(layoutInflater)
        showDemo(binding.root, R.string.demo_login)
        fun hideKeyboard() {
            WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
        }
        fun submit(register: Boolean) {
            hideKeyboard()
            component.submit(binding.userName.text.toString().trim(), !binding.password.text.isNullOrBlank(), register)
        }
        binding.fillSample.setOnClickListener {
            hideKeyboard()
            binding.userName.setText(R.string.sample_user)
            binding.password.setText(R.string.sample_input)
        }
        binding.loginSub.setOnClickListener { submit(false) }
        binding.registerSub.setOnClickListener { submit(true) }
        binding.password.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) submit(false)
            action == EditorInfo.IME_ACTION_DONE
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                component.uiState.collect { binding.render(it) }
            }
        }
    }

    private fun ActivityLoginBinding.render(state: LoginState) {
        val enabled = !state.busy && state.stage != LoginStage.STARTING
        fillSample.isEnabled = enabled
        loginSub.isEnabled = enabled
        registerSub.isEnabled = enabled
        userName.isEnabled = enabled
        password.isEnabled = enabled
        loginSub.alpha = if (enabled) 1f else 0.55f
        registerSub.alpha = loginSub.alpha
        progressBar.isVisible = state.busy
        tvLog.isVisible = state.stage != LoginStage.IDLE
        val status = when (state.stage) {
            LoginStage.STARTING -> getString(R.string.live_wait)
            LoginStage.IDLE -> ""
            LoginStage.REGISTERING -> getString(R.string.register_requesting)
            LoginStage.SIGNING_IN -> getString(R.string.login_requesting)
            LoginStage.SIGNED_IN -> getString(R.string.login_result, getString(R.string.login_successful), state.account)
            LoginStage.INVALID_LOGIN -> getString(R.string.login_failed)
            LoginStage.INVALID_REGISTER -> getString(R.string.register_failed)
        }
        val registration = when {
            state.registered -> R.string.login_complete
            state.stage == LoginStage.REGISTERING -> R.string.register_requesting
            state.stage == LoginStage.SIGNING_IN || state.stage == LoginStage.SIGNED_IN -> R.string.login_skip
            else -> R.string.login_wait
        }
        val signIn = when (state.stage) {
            LoginStage.SIGNING_IN -> R.string.login_requesting
            LoginStage.SIGNED_IN -> R.string.login_complete
            else -> R.string.login_wait
        }
        registrationStep.text = getString(R.string.login_register_step, getString(registration))
        loginStep.text = getString(R.string.login_signin_step, getString(signIn))
        tvLog.text = if (state.registered) getString(R.string.login_chain, getString(R.string.register_successful), status) else status
    }
}
