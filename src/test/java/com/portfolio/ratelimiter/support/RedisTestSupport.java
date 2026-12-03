package com.portfolio.ratelimiter.support;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiter;
import com.portfolio.ratelimiter.core.RateLimiterFactory;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.core.TimeSource;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Base class for tests that talk to the local Redis. Uses a separate DB index (15 by default, override
 * with {@code -Dredis.test.database=N}) and flushes it before every test, so tests never touch app data.
 */
public abstract class RedisTestSupport {

    public static final int TEST_DB = Integer.getInteger("redis.test.database", 15);
    public static final long LIMIT = 10;
    public static final Duration WINDOW = Duration.ofSeconds(1);

    protected static LettuceConnectionFactory connectionFactory;
    protected static StringRedisTemplate redis;

    /** A controllable clock shared by all limiters built through {@link #limiters}. */
    protected final AtomicLong clock = new AtomicLong(1_000_000L);

    @BeforeAll
    static void connect() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(
                System.getProperty("redis.test.host", "localhost"),
                Integer.getInteger("redis.test.port", 6379));
        config.setDatabase(TEST_DB);
        connectionFactory = new LettuceConnectionFactory(config);
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void disconnect() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @BeforeEach
    void flushTestDatabase() {
        redis.execute((org.springframework.data.redis.core.RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
    }

    /** Every algorithm configured to 10 requests per second, matching application.yml. */
    public static RateLimiterProperties properties(boolean logRejected) {
        return properties(logRejected, WINDOW);
    }

    /**
     * Every algorithm configured to 10 requests per {@code window} (bucket rates scaled to match).
     * Key TTLs follow the window, and Redis expires keys in <em>real</em> time while tests freeze the
     * app clock. So a test that freezes time for longer than ~1 s of wall-clock should use a long window.
     */
    public static RateLimiterProperties properties(boolean logRejected, Duration window) {
        double ratePerSecond = LIMIT * 1000.0 / window.toMillis();
        return new RateLimiterProperties(
                "test", Algorithm.TOKEN_BUCKET, false,
                new RateLimiterProperties.TokenBucket(LIMIT, ratePerSecond),
                new RateLimiterProperties.LeakingBucket(LIMIT, ratePerSecond),
                new RateLimiterProperties.Window(LIMIT, window),
                new RateLimiterProperties.SlidingLog(LIMIT, window, logRejected),
                new RateLimiterProperties.Window(LIMIT, window));
    }

    protected RateLimiterRegistry limiters(boolean logRejected) {
        return limiters(logRejected, WINDOW);
    }

    protected RateLimiterRegistry limiters(boolean logRejected, Duration window) {
        TimeSource time = clock::get;
        return new RateLimiterRegistry(RateLimiterFactory.createAll(redis, time, properties(logRejected, window)),
                Algorithm.TOKEN_BUCKET);
    }

    protected RateLimiter limiter(Algorithm algorithm) {
        return limiters(true).get(algorithm);
    }
}
