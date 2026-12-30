package com.logan.flowbus

import androidx.annotation.MainThread
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.logan.flowbus.core.EventBus
import com.logan.flowbus.core.EventSource
import com.logan.flowbus.core.EventSubscription
import com.logan.flowbus.core.ExperimentalFlowBusApi
import com.logan.flowbus.core.ReplayEventSource
import com.logan.flowbus.core.ReplayMode
import com.logan.flowbus.core.observeWhile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** 来源跟随 ViewModelStore。接收生命周期由 observe 单独指定。 */
@get:JvmSynthetic
@get:MainThread
val ViewModelStoreOwner.eventBus: EventBus get() = flowEventBusFor(this).bus

@OptIn(ExperimentalFlowBusApi::class)
@MainThread
@JvmSynthetic
fun <T : Any> EventSource<T>.observe(
    owner: LifecycleOwner, minState: Lifecycle.State = Lifecycle.State.STARTED,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate, onReceived: suspend (T) -> Unit
): EventSubscription {
    require(minState.isAtLeast(Lifecycle.State.CREATED)) { "Invalid lifecycle threshold $minState" }
    return observeWhile(owner.lifecycleScope, dispatcher, { collect ->
        owner.repeatOnLifecycle(minState) { collect() }
    }, onReceived)
}

@MainThread
@JvmSynthetic
fun <T : Any> ReplayEventSource<T>.observe(
    owner: LifecycleOwner, replay: ReplayMode, minState: Lifecycle.State = Lifecycle.State.STARTED,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate, onReceived: suspend (T) -> Unit
): EventSubscription = withReplay(replay).observe(owner, minState, dispatcher, onReceived)
