package com.logan.flowbus.core

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

/** 旧入口允许双流。新声明在同一 store 内额外固定一种模式和有效期。 */
internal class ChannelRegistry(config: FlowBusConfig, private val history: (String) -> List<Any>) {
    private val defaults = FlowBusChannelConfig().resolve(config)
    private val entries = ConcurrentHashMap<String, Entry>()
    // 显式限制返回类型，防止编译器向调用方暴露 Android 24 才提供的 KeySetView。
    val keys: Set<String> get() = entries.keys
    operator fun get(name: String) = entries[name]
    fun clear() = entries.clear()

    class Entry(
        val valueType: KClass<*>?, val config: ResolvedFlowBusChannelConfig,
        val spec: EventSpec<*>? = null, val ttlNanos: Long? = null
    ) {
        // 仅无类型旧键需要跟踪。在登记锁内修改，挂起或执行回调时不持锁、不保留业务值。
        var pendingTypes: MutableList<Class<*>>? = null
    }

    private fun checkPending(key: EventKey<*>, entry: Entry?) {
        val pending = entry?.pendingTypes ?: return
        val type = key.valueType?.javaObjectType ?: return
        require(pending.all(type::isAssignableFrom)) { "Incompatible pending publication for '${key.name}'" }
    }

    // 1.4.0 Java 字节码可以传入声明类型与 T 不一致的 EventKey，先校验再登记。
    fun bindPublication(key: EventKey<*>, value: Any): ResolvedFlowBusChannelConfig {
        require(checkNotNull(key.valueType).javaObjectType.isInstance(value)) { "Unexpected value for '${key.name}'" }
        return bind(key, null)
    }

    inline fun <R> publishUntyped(key: EventKey<*>, value: Any, send: (ResolvedFlowBusChannelConfig) -> R): R {
        val entry = beginUntyped(key, value)
        try {
            return send(entry.config)
        } finally {
            if (entry.valueType == null) finishUntyped(entry, value.javaClass)
        }
    }

    @Synchronized
    private fun beginUntyped(key: EventKey<*>, value: Any): Entry {
        val entry = entries.getOrPut(key.name) { Entry(null, defaults) }
        val bound = entry.valueType
        if (bound == null) {
            val pending = entry.pendingTypes ?: mutableListOf<Class<*>>().also { entry.pendingTypes = it }
            pending.add(value.javaClass)
        } else {
            require(bound.javaObjectType.isInstance(value)) { "Unexpected value for '${key.name}'" }
        }
        return entry
    }

    @Synchronized
    private fun finishUntyped(entry: Entry, type: Class<*>) {
        val pending = checkNotNull(entry.pendingTypes)
        pending.remove(type)
        if (pending.isEmpty()) entry.pendingTypes = null
    }

    fun checkType(key: EventKey<*>): Entry? {
        val entry = entries[key.name] ?: return null
        validateType(key, entry)
        return entry
    }

    private fun validateType(key: EventKey<*>, entry: Entry, binding: Binding<*>? = null) {
        val type = key.valueType
        require(entry.valueType == null || type == null || entry.valueType == type) {
            val location = if (binding == null) "" else " in '${binding.scopeName ?: "root"}'"
            "Event '${key.name}'$location conflicts with bound field 'type' " +
                "(bound -> requested: ${entry.valueType?.qualifiedName ?: entry.valueType?.java?.name} -> " +
                "${type?.qualifiedName ?: type?.java?.name})."
        }
    }

    fun check(binding: Binding<*>): Entry? = entries[binding.spec.name]?.let { validate(binding, it) }

    private fun validate(binding: Binding<*>, entry: Entry): Entry {
        val key = binding.spec.key
        validateType(key, entry, binding)
        val actual = entry.config
        val expected = binding.policy
        // 只报告首个冲突字段，正常路径不创建诊断集合，也不输出事件内容。
        fun conflict(field: String, bound: Any?, requested: Any?): Nothing = error(
            "Event '${key.name}' in '${binding.scopeName ?: "root"}' conflicts with bound field '$field' " +
                "(bound -> requested: $bound -> $requested)."
        )
        if (entry.spec != null && (entry.spec is ReplayEventSpec<*>) != binding.sticky) {
            if (binding.sticky) conflict("mode", "live", "replay") else conflict("mode", "replay", "live")
        }
        if (binding.sticky && actual.stickyReplay != expected.stickyReplay) {
            conflict("replay", actual.stickyReplay, expected.stickyReplay)
        }
        val buffer = if (binding.sticky) actual.stickyExtraBufferCapacity else actual.normalBufferCapacity
        val requestedBuffer = if (binding.sticky) expected.stickyExtraBufferCapacity else expected.normalBufferCapacity
        if (buffer != requestedBuffer) conflict("buffer", buffer, requestedBuffer)
        val overflow = if (binding.sticky) actual.stickyOverflowPolicy else actual.normalOverflowPolicy
        val requestedOverflow = if (binding.sticky) expected.stickyOverflowPolicy else expected.normalOverflowPolicy
        if (overflow != requestedOverflow) conflict("overflow", overflow, requestedOverflow)
        if (entry.ttlNanos != binding.ttlNanos) {
            conflict("ttl", entry.ttlNanos?.let { "${it}ns" } ?: "none", binding.ttlNanos?.let { "${it}ns" } ?: "none")
        }
        if (entry.valueType == null) validateHistory(key)
        return entry
    }

    private fun validateHistory(key: EventKey<*>) {
        val type = key.valueType ?: return
        require(history(key.name).all(type::isInstance)) { "Incompatible history for '${key.name}'" }
    }

    fun bind(binding: Binding<*>): ResolvedFlowBusChannelConfig {
        // 同一个 store 的默认配置和声明均不可变。每次先读当前登记，避免共享 scope 重建后复用旧策略。
        val spec = binding.spec
        val current = entries[spec.name]
        if (current?.spec === spec) return current.config
        if (current?.spec != null) return validate(binding, current).config
        return synchronized(this) {
            val entry = check(binding)
            if (entry?.spec != null) return@synchronized entry.config
            checkPending(spec.key, entry)
            val policy = entry?.config ?: binding.policy
            entries[spec.name] = Entry(spec.key.valueType, policy, spec, binding.ttlNanos)
            policy
        }
    }

    fun bind(key: EventKey<*>, requested: ResolvedFlowBusChannelConfig?): ResolvedFlowBusChannelConfig {
        val entry = checkType(key)
        if (entry != null && (key.valueType == null || entry.valueType != null)) {
            checkPolicy(key, entry, requested)
            return entry.config
        }
        return synchronized(this) {
            val current = checkType(key)
            if (current != null) {
                checkPolicy(key, current, requested)
                if (current.valueType == null && key.valueType != null) {
                    checkPending(key, current)
                    validateHistory(key)
                    entries[key.name] = Entry(key.valueType, current.config)
                }
                current.config
            } else {
                val policy = requested ?: defaults
                entries[key.name] = Entry(key.valueType, policy)
                policy
            }
        }
    }

    private fun checkPolicy(key: EventKey<*>, entry: Entry, requested: ResolvedFlowBusChannelConfig?) {
        check(requested == null || entry.config == requested) {
            "Event key '${key.name}' already has a bound configuration. Configure it before first use."
        }
    }
}
