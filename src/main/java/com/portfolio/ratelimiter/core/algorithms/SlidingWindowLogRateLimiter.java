package com.portfolio.ratelimiter.core.algorithms;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.AbstractLuaRateLimiter;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * One sorted set per client: score = request timestamp, member = unique request id. Exact, but memory
 * grows with the number of requests in the window (and with rejected requests when {@code log-rejected}
 * is on).
 */
public class SlidingWindowLogRateLimiter extends AbstractLuaRateLimiter {

    private final RateLimiterProperties.SlidingLog config;
    /** Short unique member ids: a per-instance random prefix plus a counter, both base-36. */
    private final String instanceId = Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36), 36);
    private final AtomicLong sequence = new AtomicLong();

    public SlidingWindowLogRateLimiter(StringRedisTemplate redis, TimeSource timeSource, String keyPrefix,
                                       RateLimiterProperties.SlidingLog config) {
        super(redis, timeSource, keyPrefix, "sliding_window_log.lua");
        this.config = config;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.SLIDING_WINDOW_LOG;
    }

    @Override
    public long limit() {
        return config.limit();
    }

    @Override
    public RateLimitResult tryAcquire(String clientId, long nowMillis) {
        String member = instanceId + "-" + Long.toString(sequence.incrementAndGet(), 36);
        return run(List.of(baseKey(clientId)), config.limit(), config.windowMillis(), nowMillis, member,
                config.logRejected() ? 1 : 0);
    }
}
