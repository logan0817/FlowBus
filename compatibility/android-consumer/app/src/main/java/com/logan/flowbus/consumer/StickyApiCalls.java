package com.logan.flowbus.consumer;

import androidx.lifecycle.ViewModelStoreOwner;
import com.logan.flowbus.FlowBusJava;
import com.logan.flowbus.core.EventChannel;

/** 新增读取入口由真实 Java 编译并进入 minified APK，不修改冻结的旧版 fixture。 */
public final class StickyApiCalls {
    private StickyApiCalls() {}

    public static <T> T peek(ViewModelStoreOwner owner, EventChannel<T> channel) {
        return owner == null
                ? FlowBusJava.peekStickyLatest(channel)
                : FlowBusJava.peekStickyLatestFrom(owner, channel);
    }
}
