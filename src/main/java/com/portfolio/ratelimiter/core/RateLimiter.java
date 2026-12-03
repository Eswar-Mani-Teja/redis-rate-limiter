package com.portfolio.ratelimiter.core;

/**
 * A distributed rate limiter. Every implementation performs its check-and-update as a single
 * Lua script in Redis, so concurrent callers (threads or app instances) can never race past the limit.
 */
public interface RateLimiter {

    Algorithm algorithm();

    /** The headline limit: bucket capacity or requests per window. */
    long limit();

    /** Checks and consumes one permit for {@code clientId} at the current time. */
    RateLimitResult tryAcquire(String clientId);

    /**
     * Checks and consumes one permit at an explicit instant. Used by the comparison simulator
     * (so all five algorithms see an identical timeline) and by deterministic tests.
     */
    RateLimitResult tryAcquire(String clientId, long nowMillis);
}
