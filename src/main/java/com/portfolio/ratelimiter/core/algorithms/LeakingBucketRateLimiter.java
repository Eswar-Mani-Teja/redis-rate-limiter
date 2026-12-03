package com.portfolio.ratelimiter.core.algorithms;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.AbstractLuaRateLimiter;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * One hash per client: {@code {level, ts}}. Models a FIFO queue of {@code capacity} requests drained at a
 * constant rate. Admission decisions match a token bucket with the same parameters; the difference is that
 * an accepted request also gets a queue delay (exposed as {@code X-RateLimit-Queue-Delay-Ms}), i.e. the
 * output is smoothed to the leak rate instead of being passed through as a burst.
 */
public class LeakingBucketRateLimiter extends AbstractLuaRateLimiter {

    private final RateLimiterProperties.LeakingBucket config;

    public LeakingBucketRateLimiter(StringRedisTemplate redis, TimeSource timeSource, String keyPrefix,
                                    RateLimiterProperties.LeakingBucket config) {
        super(redis, timeSource, keyPrefix, "leaking_bucket.lua");
        this.config = config;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.LEAKING_BUCKET;
    }

    @Override
    public long limit() {
        return config.capacity();
    }

    @Override
    public RateLimitResult tryAcquire(String clientId, long nowMillis) {
        return run(List.of(baseKey(clientId)), config.capacity(), config.leakRatePerSecond(), nowMillis);
    }
}
