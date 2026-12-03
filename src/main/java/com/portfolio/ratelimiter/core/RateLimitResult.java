package com.portfolio.ratelimiter.core;

/**
 * Outcome of a single rate-limit check.
 *
 * @param algorithm        algorithm that made the decision
 * @param allowed          whether the request may proceed
 * @param limit            the configured limit (capacity or requests per window)
 * @param remaining        requests still available right now (never negative)
 * @param retryAfterMillis when rejected: how long until a request would be allowed; 0 when allowed
 * @param queueDelayMillis leaking bucket only: how long an accepted request waits in the queue
 *                         before the bucket "leaks" it (0 for the other algorithms)
 */
public record RateLimitResult(
        Algorithm algorithm,
        boolean allowed,
        long limit,
        long remaining,
        long retryAfterMillis,
        long queueDelayMillis) {

    /** Retry-After header value: whole seconds, rounded up, at least 1 when rejected. */
    public long retryAfterSeconds() {
        if (allowed) {
            return 0;
        }
        return Math.max(1, (retryAfterMillis + 999) / 1000);
    }
}
