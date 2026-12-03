package com.portfolio.ratelimiter.core.algorithms;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.AbstractLuaRateLimiter;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/** One hash per client: {@code {tokens, ts}}. Allows bursts up to capacity, sustained rate = refill rate. */
public class TokenBucketRateLimiter extends AbstractLuaRateLimiter {

    private final RateLimiterProperties.TokenBucket config;

    public TokenBucketRateLimiter(StringRedisTemplate redis, TimeSource timeSource, String keyPrefix,
                                  RateLimiterProperties.TokenBucket config) {
        super(redis, timeSource, keyPrefix, "token_bucket.lua");
        this.config = config;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.TOKEN_BUCKET;
    }

    @Override
    public long limit() {
        return config.capacity();
    }

    @Override
    public RateLimitResult tryAcquire(String clientId, long nowMillis) {
        return run(List.of(baseKey(clientId)), config.capacity(), config.refillRatePerSecond(), nowMillis);
    }
}
