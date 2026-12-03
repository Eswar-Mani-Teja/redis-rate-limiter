package com.portfolio.ratelimiter.core.algorithms;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.AbstractLuaRateLimiter;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * One integer key per client per window: {@code <base>:<windowIndex>}. Windows are aligned to the epoch,
 * so every client's window boundary falls at the same instant.
 */
public class FixedWindowRateLimiter extends AbstractLuaRateLimiter {

    private final RateLimiterProperties.Window config;

    public FixedWindowRateLimiter(StringRedisTemplate redis, TimeSource timeSource, String keyPrefix,
                                  RateLimiterProperties.Window config) {
        super(redis, timeSource, keyPrefix, "fixed_window.lua");
        this.config = config;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.FIXED_WINDOW;
    }

    @Override
    public long limit() {
        return config.limit();
    }

    @Override
    public RateLimitResult tryAcquire(String clientId, long nowMillis) {
        long windowMs = config.windowMillis();
        long windowIndex = Math.floorDiv(nowMillis, windowMs);
        long untilEnd = (windowIndex + 1) * windowMs - nowMillis;
        String key = baseKey(clientId) + ":" + windowIndex;
        // Keep the key 100 ms past the window end so slightly late (out-of-order) callers still see it.
        return run(List.of(key), config.limit(), untilEnd, untilEnd + 100);
    }
}
