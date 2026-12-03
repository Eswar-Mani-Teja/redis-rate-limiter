package com.portfolio.ratelimiter.core;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.algorithms.FixedWindowRateLimiter;
import com.portfolio.ratelimiter.core.algorithms.LeakingBucketRateLimiter;
import com.portfolio.ratelimiter.core.algorithms.SlidingWindowCounterRateLimiter;
import com.portfolio.ratelimiter.core.algorithms.SlidingWindowLogRateLimiter;
import com.portfolio.ratelimiter.core.algorithms.TokenBucketRateLimiter;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Builds all five limiters from configuration. Used by the Spring config and by tests. */
public final class RateLimiterFactory {

    private RateLimiterFactory() {
    }

    public static List<RateLimiter> createAll(StringRedisTemplate redis, TimeSource time,
                                              RateLimiterProperties props) {
        String prefix = props.keyPrefix();
        return List.of(
                new TokenBucketRateLimiter(redis, time, prefix, props.tokenBucket()),
                new LeakingBucketRateLimiter(redis, time, prefix, props.leakingBucket()),
                new FixedWindowRateLimiter(redis, time, prefix, props.fixedWindow()),
                new SlidingWindowLogRateLimiter(redis, time, prefix, props.slidingWindowLog()),
                new SlidingWindowCounterRateLimiter(redis, time, prefix, props.slidingWindowCounter()));
    }
}
