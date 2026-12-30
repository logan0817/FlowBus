package com.logan.flowbus.consumer;

import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelStoreOwner;
import com.logan.flowbus.FlowBusJava;
import com.logan.flowbus.core.*;

/** 在独立 Android 消费者中检查 Java 泛型、SAM、无参事件和只读 Replay。 */
final class StreamApiCalls {
    static void verify(LifecycleOwner owner, ViewModelStoreOwner source, EventBus kotlinBus) {
        EventBus javaBus = FlowBusJava.eventBus(source);
        if (javaBus != kotlinBus || javaBus == FlowBus.global()) throw new AssertionError("Wrong owner source");
        ReplayEventSpec<Integer> progress = Events.replay("consumer.owner.progress", Integer.class);
        javaBus.stream(progress).tryPublish(42);
        if (!Integer.valueOf(42).equals(kotlinBus.stream(progress).consumeLatest())) {
            throw new AssertionError("Java and Kotlin must share the owner store");
        }
        EventSpec<String> spec = Events.event("consumer.login", String.class);
        EventStream<String> login = FlowBus.global().stream(spec);
        EventSubscription subscription = FlowBusJava.observe(owner, login.asSource(), value -> {
            throw new AssertionError("Receiver is inactive");
        });
        if (!login.tryPublish("login").getAccepted()) throw new AssertionError();
        FlowBusDiagnosticChannel channel = login.asSource().diagnosticChannel();
        if (channel == null || channel.isSticky() || !channel.equals(login.diagnosticChannel())) {
            throw new AssertionError("Unexpected live channel identity");
        }
        subscription.cancel();
        SignalStream signal = FlowBus.global().stream(Events.signal("consumer.signal"));
        FlowBusJava.observe(owner, signal, () -> { throw new AssertionError(); }).cancel();
        FlowBusJava.observe(owner, signal.asSource(), () -> { throw new AssertionError(); }).cancel();
        signal.tryPublish();
        ReplayEventStream<String> last = FlowBus.global().stream(Events.replay("consumer.last", String.class));
        last.tryPublish("ready");
        if (!"ready".equals(last.asSource().peekLatest())) throw new AssertionError();
        last.clearReplay();
    }
}
