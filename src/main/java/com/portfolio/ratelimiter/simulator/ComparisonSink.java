package com.portfolio.ratelimiter.simulator;

import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.RateLimiter;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.metrics.MetricsCollector;

/** Runs one simulated request through all five algorithms with the same timestamp. */
final class ComparisonSink implements RequestSink {

    private final RateLimiterRegistry registry;
    private final MetricsCollector metrics;
    private final ComparisonRecorder recorder;
    private final String clientPrefix;

    ComparisonSink(RateLimiterRegistry registry, MetricsCollector metrics, ComparisonRecorder recorder,
                   String clientPrefix) {
        this.registry = registry;
        this.metrics = metrics;
        this.recorder = recorder;
        this.clientPrefix = clientPrefix;
    }

    @Override
    public void send(String clientId) {
        long now = System.currentTimeMillis();
        String id = clientPrefix + clientId;
        for (RateLimiter limiter : registry.all()) {
            RateLimitResult result = limiter.tryAcquire(id, now);
            metrics.recordComparison(limiter.algorithm(), result.allowed());
            if (result.allowed()) {
                recorder.recordAllowed(limiter.algorithm(), clientId, now);
            }
        }
    }
}
