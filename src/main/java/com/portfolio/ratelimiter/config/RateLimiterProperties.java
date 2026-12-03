package com.portfolio.ratelimiter.config;

import com.portfolio.ratelimiter.core.Algorithm;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * All limits live in application.yml under {@code ratelimiter.*}.
 *
 * @param keyPrefix        prefix for every Redis key the limiter writes
 * @param defaultAlgorithm algorithm active at startup (switchable at runtime)
 * @param failOpen         if Redis is unreachable: true lets traffic through, false returns 503
 */
@Validated
@ConfigurationProperties(prefix = "ratelimiter")
public record RateLimiterProperties(
        @DefaultValue("rl") @NotBlank String keyPrefix,
        @DefaultValue("TOKEN_BUCKET") @NotNull Algorithm defaultAlgorithm,
        @DefaultValue("true") boolean failOpen,
        @NotNull @Valid TokenBucket tokenBucket,
        @NotNull @Valid LeakingBucket leakingBucket,
        @NotNull @Valid Window fixedWindow,
        @NotNull @Valid SlidingLog slidingWindowLog,
        @NotNull @Valid Window slidingWindowCounter) {

    /** Bucket holds up to {@code capacity} tokens and gains {@code refillRatePerSecond} per second. */
    public record TokenBucket(@Positive long capacity, @Positive double refillRatePerSecond) {
    }

    /** Queue of up to {@code capacity} requests that drains at {@code leakRatePerSecond}. */
    public record LeakingBucket(@Positive long capacity, @Positive double leakRatePerSecond) {
    }

    /** At most {@code limit} requests per {@code window}. */
    public record Window(@Positive long limit, @NotNull Duration window) {
        public long windowMillis() {
            return window.toMillis();
        }
    }

    /**
     * Sliding window log settings.
     *
     * @param logRejected true (default): rejected requests are also written to the log, so a client
     *                    that keeps hammering stays blocked; false: only accepted requests are logged
     */
    public record SlidingLog(@Positive long limit, @NotNull Duration window,
                             @DefaultValue("true") boolean logRejected) {
        public long windowMillis() {
            return window.toMillis();
        }
    }
}
