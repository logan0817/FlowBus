package com.logan.flowbusapp.login.event

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.event
import com.logan.flowbus.core.observe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class LoginStage { STARTING, IDLE, REGISTERING, SIGNING_IN, SIGNED_IN, INVALID_LOGIN, INVALID_REGISTER }
internal data class LoginState(
    val stage: LoginStage,
    val registered: Boolean = false,
    val account: String = ""
) {
    val busy get() = stage == LoginStage.REGISTERING || stage == LoginStage.SIGNING_IN
}

/** 每个页面实例拥有自己的登录流程。页面重建后只恢复显示，不重复发起请求。 */
class LoginComponent : ViewModel() {
    private val session = FlowBus().openScope("login", closeWhen = viewModelScope)
    private val registered = session[event<RegisterEvent>("auth.registered")]
    private val signedIn = session[event<LoginEvent>("auth.signedIn")]
    private val state = MutableStateFlow(LoginState(LoginStage.STARTING))
    internal val uiState = state.asStateFlow()

    init {
        val registration = registered.observe(viewModelScope) { event ->
            signIn(event.userName, afterRegistration = true)
        }
        val login = signedIn.observe(viewModelScope) { event ->
            state.value = state.value.copy(stage = LoginStage.SIGNED_IN, account = event.userName)
        }
        viewModelScope.launch {
            awaitAllSubscribed(registration, login)
            state.value = LoginState(LoginStage.IDLE)
        }
    }

    fun submit(account: String, hasPassword: Boolean, register: Boolean) {
        if (state.value.busy || state.value.stage == LoginStage.STARTING) return
        if (account.isBlank() || !hasPassword) {
            state.value = LoginState(if (register) LoginStage.INVALID_REGISTER else LoginStage.INVALID_LOGIN)
            return
        }
        viewModelScope.launch {
            if (register) {
                state.value = LoginState(LoginStage.REGISTERING)
                delay(700)
                registered.emit(RegisterEvent(account))
            } else signIn(account, afterRegistration = false)
        }
    }

    private suspend fun signIn(account: String, afterRegistration: Boolean) {
        state.value = LoginState(LoginStage.SIGNING_IN, registered = afterRegistration)
        delay(700)
        signedIn.emit(LoginEvent(account))
    }
}
