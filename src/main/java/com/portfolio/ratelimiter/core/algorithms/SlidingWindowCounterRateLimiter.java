package com.portfolio.ratelimiter.core.algorithms;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.AbstractLuaRateLimiter;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Two integer keys per client (current and previous window). The previous window's count is weighted by
 * how much of it still overlaps the sliding window ending now.
 */
public class SlidingWindowCounterRateLimiter extends AbstractLuaRateLimiter {

    private final RateLimiterProperties.Window config;

    public SlidingWindowCounterRateLimiter(StringRedisTemplate redis, TimeSource timeSource, String keyPrefix,
                                           RateLimiterProperties.Window config) {
        super(redis, timeSource, keyPrefix, "sliding_window_counter.lua");
        this.config = config;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.SLIDING_WINDOW_COUNTER;
    }

    @Override
    public long limit() {
        return config.limit();
    }

    @Override
    public RateLimitResult tryAcquire(String clientId, long nowMillis) {
        long windowMs = config.windowMillis();
        long windowIndex = Math.floorDiv(nowMillis, windowMs);
        long elapsed = nowMillis - windowIndex * windowMs;
        String base = baseKey(clientId);
        String current = base + ":" + windowIndex;
        String previous = base + ":" + (windowIndex - 1);
        // The current counter must survive the rest of this window plus the whole next one (+100 ms slack).
        long ttl = (windowMs - elapsed) + windowMs + 100;
        return run(List.of(current, previous), config.limit(), windowMs, elapsed, ttl);
    }
}
