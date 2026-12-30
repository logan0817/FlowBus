package com.logan.flowbus.benchmark;

import com.logan.flowbus.core.*;
import org.openjdk.jmh.annotations.*;
import java.util.concurrent.TimeUnit;

/** 每批 128 次发布，与旧 noSubscribers 负载采用相同批大小。仅用新候选运行。 */
@State(Scope.Thread)
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class EventStreamBenchmark {
    @Param({"bus"}) public String adapter;
    @Param({"legacy", "legacyResult", "bound", "lookup", "replay", "ttl", "activeLegacy", "activeBound"}) public String scenario;
    private final FlowBus bus = new FlowBus();
    private final EventSpec<Integer> spec = Events.event("benchmark.live", Integer.class);
    private final EventKey<Integer> key = EventKeyKt.eventKey("benchmark.live", Integer.class);
    private EventStream<Integer> stream;
    private ActiveStreamProbe probe;

    @Setup public void setup() {
        if (scenario.equals("ttl") || scenario.equals("replay")) {
            Long ttl = scenario.equals("ttl") ? 60000L : null;
            stream = bus.stream(Events.replay("benchmark.replay", Integer.class, 1, 0, null, ttl));
        } else {
            stream = bus.stream(spec);
        }
        if (scenario.startsWith("active")) probe = new ActiveStreamProbe(stream.flow(null));
        else stream.flow(null);
    }

    @TearDown public void tearDown() {
        if (probe != null) probe.close();
    }

    @Benchmark public int batch() {
        int accepted = 0;
        switch (scenario) {
            case "legacy":
                for (int i = 0; i < 128; i++) if (bus.post(key, i)) accepted++;
                break;
            case "activeLegacy":
            case "legacyResult":
                for (int i = 0; i < 128; i++) if (bus.tryPostResult(key, i).getAccepted()) accepted++;
                break;
            case "lookup":
                for (int i = 0; i < 128; i++) if (bus.stream(spec).tryPublish(i).getAccepted()) accepted++;
                break;
            default:
                for (int i = 0; i < 128; i++) if (stream.tryPublish(i).getAccepted()) accepted++;
        }
        if (accepted != 128) throw new AssertionError("Unexpected rejections");
        if (probe != null) probe.verifyBatch(128);
        return accepted;
    }
}
