package com.logan.flowbus.core

import com.logan.flowbus.core.FlowBusStore.StickyValue
import java.util.TreeMap

/**
 * 单条流的已提交历史。发布方也以本对象为锁，保证登记和快照之间不会插入一次发布。
 * 锁内只更新历史和读取单调时钟。恢复协程和调用业务代码由发布方在解锁后完成。
 */
internal class ReplayHistory(
    private val capacity: Int,
    private val ttlNanos: Long?,
    private val nanoTime: () -> Long
) {
    // 默认容量 1 不需要树节点和装箱键。多条历史按入队顺序排列，提交时间可能逆序。
    private var single: StickyValue? = null
    private val entries = if (capacity > 1) TreeMap<Long, StickyValue>() else null

    @Volatile
    var generation = 0L
        private set

    @Synchronized
    fun prepare(value: Any) = StickyValue(generation, value)

    @Synchronized
    fun commitIfCurrent(item: StickyValue) {
        if (item.generation != generation || !item.commit()) return
        if (ttlNanos != null) {
            val now = nanoTime()
            evictExpired(now)
            item.committedAt = now
        }
        if (capacity == 1) {
            val current = single
            if (current == null || item.order > current.order) single = item
        } else if (entries != null) {
            entries[item.order] = item
            while (entries.size > capacity) entries.pollFirstEntry()
        }
    }

    @Synchronized
    fun clear() {
        generation++
        single = null
        entries?.clear()
    }

    @Synchronized
    fun consumeLatestAndReset(): Any? {
        val value = peekLatest() ?: return null
        clear()
        return value
    }

    @Synchronized
    fun peekLatest(): Any? {
        prune()
        return latest()?.value
    }

    @Synchronized
    fun values(): List<Any> {
        prune()
        return entries?.values?.map { it.value } ?: listOfNotNull(single?.value)
    }

    @Synchronized
    fun size(): Int {
        prune()
        return entries?.size ?: if (single == null) 0 else 1
    }

    @Synchronized
    fun snapshot(mode: ReplayMode): Snapshot {
        prune()
        val values = when (mode) {
            ReplayMode.NONE -> emptyList()
            ReplayMode.LATEST -> listOfNotNull(latest())
            ReplayMode.ALL -> entries?.values?.toList() ?: listOfNotNull(single)
        }
        return Snapshot(generation, values)
    }

    // 快照中的回放项可能在上一条回调挂起期间过期。实时投递不经过此检查。
    fun isFresh(item: StickyValue) = ttlNanos == null || nanoTime() - item.committedAt < ttlNanos

    private fun latest(): StickyValue? = single ?: entries?.lastEntry()?.value

    private fun prune() {
        if (ttlNanos != null) evictExpired(nanoTime())
    }

    private fun evictExpired(now: Long) {
        val ttl = ttlNanos ?: return
        single?.let { if (now - it.committedAt >= ttl) single = null }
        val iterator = entries?.values?.iterator() ?: return
        while (iterator.hasNext()) {
            if (now - iterator.next().committedAt >= ttl) iterator.remove()
        }
    }

    class Snapshot(val generation: Long, val values: List<StickyValue>)
}
