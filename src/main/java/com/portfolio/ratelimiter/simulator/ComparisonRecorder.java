package com.portfolio.ratelimiter.simulator;

import com.portfolio.ratelimiter.core.Algorithm;
import java.util.EnumMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Remembers when each algorithm admitted each client's requests, so the report can compute the accuracy
 * metric that matters: the most requests a single client got through in any rolling window.
 */
final class ComparisonRecorder {

    private static final int MAX_EVENTS = 2_000_000;

    private final Map<Algorithm, Map<String, Queue<Long>>> allowed = new EnumMap<>(Algorithm.class);
    private final AtomicInteger events = new AtomicInteger();

    ComparisonRecorder() {
        for (Algorithm a : Algorithm.values()) {
            allowed.put(a, new ConcurrentHashMap<>());
        }
    }

    void recordAllowed(Algorithm algorithm, String clientId, long timestamp) {
        if (events.incrementAndGet() > MAX_EVENTS) {
            return; // bounded memory for very long runs; the peak is already established by then
        }
        allowed.get(algorithm).computeIfAbsent(clientId, k -> new ConcurrentLinkedQueue<>()).add(timestamp);
    }

    /** Max number of admitted requests for one client inside any interval {@code (t - windowMs, t]}. */
    long peakInRollingWindow(Algorithm algorithm, long windowMs) {
        long peak = 0;
        for (Queue<Long> queue : allowed.get(algorithm).values()) {
            long[] ts = queue.stream().mapToLong(Long::longValue).sorted().toArray();
            int start = 0;
            for (int end = 0; end < ts.length; end++) {
                while (ts[end] - ts[start] >= windowMs) {
                    start++;
                }
                peak = Math.max(peak, end - start + 1);
            }
        }
        return peak;
    }
}
