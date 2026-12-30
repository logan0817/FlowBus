package com.logan.flowbus.benchmark;

import org.openjdk.jmh.annotations.*;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class EmitPathBenchmark {
    @Param({"bus"}) public String adapter;
    @Param({"steady", "subscribe", "inlineBatch", "active1"}) public String scenario;
    private EmitPathWorkload workload;
    @Setup public void setup() { workload = new EmitPathWorkload(adapter, scenario); }
    @TearDown public void tearDown() { workload.close(); }
    @AuxCounters(AuxCounters.Type.EVENTS)
    @State(Scope.Thread)
    public static class Counts {
        public long sent;
        public long received;
        public long workerCpuNanos;
        private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        private long start;

        // 每轮只读两次时钟，避免逐次计时影响发布路径。仅统计运行本基准的工作线程。
        @Setup(Level.Iteration) public void begin() {
            if (!threads.isCurrentThreadCpuTimeSupported() || !threads.isThreadCpuTimeEnabled()) {
                throw new IllegalStateException("EmitPathBenchmark requires enabled thread CPU time");
            }
            start = threads.getCurrentThreadCpuTime();
        }

        @TearDown(Level.Iteration) public void end() {
            workerCpuNanos = threads.getCurrentThreadCpuTime() - start;
            if (start < 0 || workerCpuNanos <= 0) throw new IllegalStateException("Invalid worker CPU time");
        }
    }
    @Benchmark public long batch(Counts counts) {
        Workload.Result result = workload.run();
        counts.sent += result.getSent();
        counts.received += result.getReceived();
        return result.getDigest();
    }
}
