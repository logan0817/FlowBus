package com.logan.flowbus.benchmark

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 在 JMH 工作线程内同步收集。校验每次投递的值和每批总数，避免丢事件令结果虚高。 */
class ActiveStreamProbe(flow: Flow<Int>) {
    private var received = 0
    private val collector = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
        flow.collect { value ->
            check(value == received) { "Expected $received, received $value" }
            received++
        }
    }

    fun verifyBatch(expected: Int) {
        check(collector.isActive && received == expected) { "Received $received of $expected" }
        received = 0
    }

    fun close() = runBlocking { collector.cancelAndJoin() }
}
