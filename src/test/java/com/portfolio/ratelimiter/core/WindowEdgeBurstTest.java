package com.portfolio.ratelimiter.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.ratelimiter.support.RedisTestSupport;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The classic fixed-window weakness: a client sends a full limit just before a window boundary and another
 * full limit just after it, getting 2x the limit through within a few milliseconds.
 */
class WindowEdgeBurstTest extends RedisTestSupport {

    private static final long BOUNDARY = 60_000; // a multiple of the 1s window
    private static final long EDGE_OFFSET = 10;  // ms before/after the boundary

    private Map<Algorithm, Integer> runWindowEdgeBurst() {
        RateLimiterRegistry registry = limiters(true);
        Map<Algorithm, Integer> allowed = new EnumMap<>(Algorithm.class);
        for (Algorithm a : Algorithm.values()) {
            allowed.put(a, 0);
        }
        for (long t : new long[] {BOUNDARY - EDGE_OFFSET, BOUNDARY + EDGE_OFFSET}) {
            clock.set(t);
            for (int i = 0; i < LIMIT; i++) {
                for (RateLimiter limiter : registry.all()) {
                    if (limiter.tryAcquire("edge-client").allowed()) {
                        allowed.merge(limiter.algorithm(), 1, Integer::sum);
                    }
                }
            }
        }
        return allowed;
    }

    @Test
    void fixedWindowLetsTwiceTheLimitThroughAcrossTheBoundary() {
        Map<Algorithm, Integer> allowed = runWindowEdgeBurst();
        assertThat(allowed.get(Algorithm.FIXED_WINDOW)).isEqualTo((int) (2 * LIMIT));
    }

    @Test
    void slidingWindowLogNeverExceedsTheLimitAcrossTheBoundary() {
        Map<Algorithm, Integer> allowed = runWindowEdgeBurst();
        assertThat(allowed.get(Algorithm.SLIDING_WINDOW_LOG)).isEqualTo((int) LIMIT);
    }

    @Test
    void otherAlgorithmsStayCloseToTheLimitOverTwentyMilliseconds() {
        Map<Algorithm, Integer> allowed = runWindowEdgeBurst();
        // Sliding counter: previous window weighted 0.99 -> 9.9 + current; at most one extra slips through.
        assertThat(allowed.get(Algorithm.SLIDING_WINDOW_COUNTER)).isBetween((int) LIMIT, (int) LIMIT + 1);
        // Buckets: full burst of 10, then only 20 ms of refill/leak (0.2 of a request).
        assertThat(allowed.get(Algorithm.TOKEN_BUCKET)).isEqualTo((int) LIMIT);
        assertThat(allowed.get(Algorithm.LEAKING_BUCKET)).isEqualTo((int) LIMIT);
    }
}
