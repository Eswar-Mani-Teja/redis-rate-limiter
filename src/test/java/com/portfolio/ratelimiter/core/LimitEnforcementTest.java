package com.portfolio.ratelimiter.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.ratelimiter.support.RedisTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Basic limit enforcement for each algorithm, with a frozen clock so results are exact. */
class LimitEnforcementTest extends RedisTestSupport {

    @ParameterizedTest
    @EnumSource(Algorithm.class)
    void allowsExactlyTheLimitThenRejects(Algorithm algorithm) {
        RateLimiter limiter = limiter(algorithm);
        clock.set(5_500); // middle of a 1s window

        for (int i = 0; i < LIMIT; i++) {
            RateLimitResult r = limiter.tryAcquire("alice");
            assertThat(r.allowed()).as("request %d", i + 1).isTrue();
            assertThat(r.remaining()).isEqualTo(LIMIT - i - 1);
        }

        RateLimitResult rejected = limiter.tryAcquire("alice");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
        assertThat(rejected.retryAfterMillis()).isPositive();
        assertThat(rejected.retryAfterSeconds()).isGreaterThanOrEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(Algorithm.class)
    void clientsAreIsolated(Algorithm algorithm) {
        RateLimiter limiter = limiter(algorithm);
        clock.set(5_500);
        for (int i = 0; i < LIMIT; i++) {
            limiter.tryAcquire("alice");
        }
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Algorithm.class)
    void recoversAfterRetryAfterHasPassed(Algorithm algorithm) {
        RateLimiter limiter = limiter(algorithm);
        clock.set(5_500);
        for (int i = 0; i < LIMIT; i++) {
            limiter.tryAcquire("alice");
        }
        RateLimitResult rejected = limiter.tryAcquire("alice");
        assertThat(rejected.allowed()).isFalse();

        // With log-rejected on, the rejected attempt itself occupies the sliding log; Retry-After
        // accounts for that, so waiting exactly that long must be enough for every algorithm.
        clock.addAndGet(rejected.retryAfterMillis());
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
    }

    @Test
    void tokenBucketRefillsAtConfiguredRate() {
        RateLimiter limiter = limiter(Algorithm.TOKEN_BUCKET);
        clock.set(10_000);
        for (int i = 0; i < LIMIT; i++) {
            limiter.tryAcquire("alice");
        }
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();

        clock.addAndGet(300); // 10 tokens/s -> 3 tokens
        int allowed = 0;
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire("alice").allowed()) {
                allowed++;
            }
        }
        assertThat(allowed).isEqualTo(3);
    }

    @Test
    void leakingBucketReportsQueueDelay() {
        RateLimiter limiter = limiter(Algorithm.LEAKING_BUCKET);
        clock.set(10_000);
        RateLimitResult first = limiter.tryAcquire("alice");
        RateLimitResult second = limiter.tryAcquire("alice");
        RateLimitResult third = limiter.tryAcquire("alice");
        // Leak rate 10/s: each queued request adds 100 ms of delay.
        assertThat(first.queueDelayMillis()).isZero();
        assertThat(second.queueDelayMillis()).isEqualTo(100);
        assertThat(third.queueDelayMillis()).isEqualTo(200);
    }

    @Test
    void slidingLogWithLogRejectedKeepsHammeringClientBlocked() {
        RateLimiter logAll = limiters(true).get(Algorithm.SLIDING_WINDOW_LOG);
        clock.set(10_000);
        for (int i = 0; i < LIMIT; i++) {
            logAll.tryAcquire("alice");
        }
        // Retry every 50 ms (20/s, twice the limit) for two seconds. Every attempt is logged, so the
        // window always holds >= limit entries and the client never gets through.
        for (int i = 0; i < 40; i++) {
            clock.addAndGet(50);
            assertThat(logAll.tryAcquire("alice").allowed()).as("retry %d", i + 1).isFalse();
        }
        // The log now holds one second's worth of rejected attempts: 2x the limit.
        assertThat(redis.opsForZSet().zCard("test:sliding-log:alice")).isEqualTo(2 * LIMIT);
    }

    @Test
    void slidingLogAcceptedOnlyFreesSlotsAsAcceptedRequestsAge() {
        RateLimiter acceptedOnly = limiters(false).get(Algorithm.SLIDING_WINDOW_LOG);
        clock.set(10_000);
        for (int i = 0; i < LIMIT; i++) {
            acceptedOnly.tryAcquire("alice");
        }
        for (int i = 0; i < 9; i++) {
            clock.addAndGet(100);
            assertThat(acceptedOnly.tryAcquire("alice").allowed()).isFalse();
        }
        clock.addAndGet(100); // exactly one window after the accepted burst
        assertThat(acceptedOnly.tryAcquire("alice").allowed()).isTrue();
        // Only the accepted requests were ever stored.
        assertThat(redis.opsForZSet().zCard("test:sliding-log:alice")).isEqualTo(1);
    }
}
