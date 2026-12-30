package com.logan.flowbusapp;

import androidx.lifecycle.LifecycleOwner;
import com.logan.flowbus.FlowBusJava;
import com.logan.flowbus.core.EventSubscription;
import com.logan.flowbus.core.Events;
import com.logan.flowbus.core.FlowBus;
import com.logan.flowbus.core.SignalStream;

final class JavaRefreshListener {
    static EventSubscription attach(LifecycleOwner owner, Runnable reload) {
        SignalStream refresh = FlowBus.global().stream(Events.signal("home.refresh"));
        return FlowBusJava.observe(owner, refresh.asSource(), reload);
    }
}
