package com.portfolio.ratelimiter.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.ratelimiter.support.RedisTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 100 platform threads released at the same instant, all hammering one client. Because each check-and-update
 * is a single Lua script, Redis serialises them and exactly {@code LIMIT} get through. The clock is frozen so
 * no refill/window roll can legitimately admit extra requests during the test.
 */
class ConcurrencyTest extends RedisTestSupport {

    private static final int THREADS = 100;
    private static final int REQUESTS_PER_THREAD = 20;

    @ParameterizedTest
    @EnumSource(Algorithm.class)
    void hundredThreadsNeverExceedTheLimit(Algorithm algorithm) throws Exception {
        // 1-hour window/rate: TTLs are then an hour, so real-time key expiry cannot reset state while the
        // app clock is frozen, however long 2000 contended requests take. This test is about atomicity only.
        RateLimiter limiter = limiters(true, Duration.ofHours(1)).get(algorithm);
        clock.set(7_500);

        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    for (int i = 0; i < REQUESTS_PER_THREAD; i++) {
                        if (limiter.tryAcquire("shared-client").allowed()) {
                            allowed.incrementAndGet();
                        } else {
                            rejected.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get(); // propagate any exception from a worker
            }
        }

        assertThat(allowed.get()).isEqualTo((int) LIMIT);
        assertThat(allowed.get() + rejected.get()).isEqualTo(THREADS * REQUESTS_PER_THREAD);
    }
}
