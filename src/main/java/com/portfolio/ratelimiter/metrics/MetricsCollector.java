package com.portfolio.ratelimiter.metrics;

import com.portfolio.ratelimiter.core.Algorithm;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.stereotype.Component;

/**
 * Lock-free per-second counters. The filter records live decisions; the comparison simulator records one
 * decision per algorithm per simulated request. {@link #drainSecond()} is called once a second by the
 * broadcaster, which turns the counts into a per-second rate.
 */
@Component
public class MetricsCollector {

    public record Counts(long allowed, long rejected) {
    }

    private final LongAdder liveAllowed = new LongAdder();
    private final LongAdder liveRejected = new LongAdder();
    private final Map<Algorithm, LongAdder[]> perSecond = new EnumMap<>(Algorithm.class);
    private final Map<Algorithm, LongAdder[]> totals = new EnumMap<>(Algorithm.class);

    public MetricsCollector() {
        for (Algorithm a : Algorithm.values()) {
            perSecond.put(a, new LongAdder[] {new LongAdder(), new LongAdder()});
            totals.put(a, new LongAdder[] {new LongAdder(), new LongAdder()});
        }
    }

    public void recordLive(boolean allowed) {
        (allowed ? liveAllowed : liveRejected).increment();
    }

    public void recordComparison(Algorithm algorithm, boolean allowed) {
        int idx = allowed ? 0 : 1;
        perSecond.get(algorithm)[idx].increment();
        totals.get(algorithm)[idx].increment();
    }

    public void resetComparisonTotals() {
        totals.values().forEach(pair -> {
            pair[0].reset();
            pair[1].reset();
        });
    }

    public Map<Algorithm, Counts> comparisonTotals() {
        Map<Algorithm, Counts> out = new EnumMap<>(Algorithm.class);
        totals.forEach((a, pair) -> out.put(a, new Counts(pair[0].sum(), pair[1].sum())));
        return Collections.unmodifiableMap(out);
    }

    /** Snapshot of one second of traffic; resets the per-second counters. */
    public SecondSnapshot drainSecond() {
        Map<Algorithm, Counts> comparison = new EnumMap<>(Algorithm.class);
        perSecond.forEach((a, pair) -> comparison.put(a, new Counts(pair[0].sumThenReset(), pair[1].sumThenReset())));
        return new SecondSnapshot(new Counts(liveAllowed.sumThenReset(), liveRejected.sumThenReset()), comparison);
    }

    public record SecondSnapshot(Counts live, Map<Algorithm, Counts> comparison) {
    }
}
