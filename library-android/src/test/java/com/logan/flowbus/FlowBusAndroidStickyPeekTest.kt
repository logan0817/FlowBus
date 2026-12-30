package com.logan.flowbus

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.logan.flowbus.core.FlowBusChannelConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FlowBusAndroidStickyPeekTest {
    @After
    fun tearDown() {
        FlowBusAndroid.resetForTests()
    }

    @Test
    fun `global owner and java peeks preserve replay and source isolation`() = runTest {
        val owner = TestOwner()
        val channel = eventChannel<String>("android.peek")
        try {
            channel.postSticky("global")
            channel.postStickyTo(owner, "owner")
            assertEquals("global", peekStickyLatestEvent<String>(channel.name))
            assertEquals("owner", peekStickyLatestEvent<String>(owner, channel.name))
            assertEquals("global", channel.peekStickyLatest())
            assertEquals("owner", channel.peekStickyLatestFrom(owner))
            assertEquals("global", FlowBusJava.peekStickyLatest(channel))
            assertEquals("owner", FlowBusJava.peekStickyLatestFrom(owner, channel))
            assertEquals("global", channel.stickyFlow().first())
            assertEquals("owner", channel.stickyFlowFrom(owner).first())
            assertEquals("owner", channel.consumeStickyLatestFrom(owner))
            assertNull(channel.peekStickyLatestFrom(owner))
            assertEquals("global", channel.peekStickyLatest())
        } finally {
            owner.viewModelStore.clear()
        }
    }

    @Test
    fun `unknown peek leaves channel unbound and type mismatch preserves replay`() {
        val source = FlowEventBus()
        assertNull(source.peekStickyLatestEvent("android.peek.type", Int::class))
        val channel = eventChannel<String>("android.peek.type")
        assertNull(source.inspectChannel(channel.asEventKey()))
        source.configureChannel(channel.asEventKey(), FlowBusChannelConfig(stickyReplay = 2))
        source.post(channel.name, "value", String::class, isSticky = true)
        assertThrows(IllegalArgumentException::class.java) {
            source.peekStickyLatestEvent(channel.name, Int::class)
        }
        assertEquals("value", source.consumeStickyLatestEvent(channel.name, String::class))
    }

    private class TestOwner : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
}
