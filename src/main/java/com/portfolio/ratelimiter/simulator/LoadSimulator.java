package com.portfolio.ratelimiter.simulator;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.metrics.MetricsCollector;
import com.portfolio.ratelimiter.metrics.RedisMemoryService;
import com.portfolio.ratelimiter.web.WebConfig;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * Multi-threaded load generator. Each (client, thread) pair is a virtual thread that follows the chosen
 * {@link TrafficPattern} on an absolute schedule (so slow responses don't stretch the pattern).
 */
@Service
public class LoadSimulator {

    private static final Logger log = LoggerFactory.getLogger(LoadSimulator.class);

    private final RateLimiterRegistry registry;
    private final MetricsCollector metrics;
    private final RedisMemoryService memory;
    private final RateLimiterProperties props;
    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private volatile Run current;
    private volatile ComparisonReport lastReport;

    public LoadSimulator(RateLimiterRegistry registry, MetricsCollector metrics, RedisMemoryService memory,
                         RateLimiterProperties props, Environment env) {
        this.registry = registry;
        this.metrics = metrics;
        this.memory = memory;
        this.props = props;
        this.env = env;
    }

    /** One simulation run. */
    private static final class Run {
        final String id;
        final SimulationConfig config;
        final RequestSink sink;
        final ComparisonRecorder recorder; // null in LIVE mode
        final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        final AtomicBoolean active = new AtomicBoolean(true);
        final LongAdder sent = new LongAdder();
        final LongAdder errors = new LongAdder();
        final long startedAt = System.currentTimeMillis();
        final Map<Algorithm, Long> peakBytes = new ConcurrentHashMap<>();
        final Map<Algorithm, Long> peakKeys = new ConcurrentHashMap<>();
        volatile long endedAt;

        Run(String id, SimulationConfig config, RequestSink sink, ComparisonRecorder recorder) {
            this.id = id;
            this.config = config;
            this.sink = sink;
            this.recorder = recorder;
        }

        String clientPrefix() {
            return "cmp-" + id + "-";
        }

        void send(String clientId) {
            try {
                sink.send(clientId);
                sent.increment();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                errors.increment();
            }
        }
    }

    public synchronized SimulationStatus start(SimulationConfig requested) {
        Run running = current;
        if (running != null && running.active.get()) {
            throw new IllegalStateException("A simulation is already running (" + running.id + "); stop it first");
        }
        SimulationConfig config = (requested != null ? requested : SimulationConfig.empty())
                .withDefaults(props.fixedWindow().limit());
        String runId = Long.toString(System.currentTimeMillis() % 2_176_782_336L, 36); // 6 base-36 chars

        Run run;
        if (config.mode() == SimulationMode.COMPARISON) {
            metrics.resetComparisonTotals();
            ComparisonRecorder recorder = new ComparisonRecorder();
            run = new Run(runId, config,
                    new ComparisonSink(registry, metrics, recorder, "cmp-" + runId + "-"), recorder);
        } else {
            URI target = URI.create("http://localhost:" + port() + WebConfig.RATE_LIMITED_PATH);
            run = new Run(runId, config, new HttpRequestSink(http, target), null);
        }
        current = run;

        Run r = run;
        for (int c = 0; c < config.clients(); c++) {
            String clientId = "client-" + (c + 1);
            long clientPhase = ThreadLocalRandom.current().nextLong(1_000_000_000L); // de-sync STEADY clients
            for (int t = 0; t < config.threadsPerClient(); t++) {
                int threadIndex = t;
                r.executor.submit(() -> worker(r, clientId, threadIndex, clientPhase));
            }
        }
        if (config.mode() == SimulationMode.COMPARISON) {
            r.executor.submit(() -> sampleMemoryLoop(r));
        }
        if (config.durationSeconds() > 0) {
            r.executor.submit(() -> {
                try {
                    Thread.sleep(config.durationSeconds() * 1000L);
                    stop(r);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        log.info("Simulation {} started: {}", runId, config);
        return status();
    }

    public SimulationStatus stop() {
        Run run = current;
        if (run != null) {
            stop(run);
        }
        return status();
    }

    private void stop(Run run) {
        synchronized (this) {
            if (!run.active.compareAndSet(true, false)) {
                return;
            }
            run.endedAt = System.currentTimeMillis();
        }
        if (run.config.mode() == SimulationMode.COMPARISON) {
            sampleMemory(run);
            lastReport = buildReport(run);
            log.info("Comparison {} finished:\n{}", run.id, lastReport.markdown());
        }
        run.executor.shutdownNow();
        log.info("Simulation {} stopped after {} requests ({} errors)", run.id, run.sent.sum(), run.errors.sum());
    }

    public SimulationStatus status() {
        Run run = current;
        if (run == null) {
            return new SimulationStatus(false, null, null, 0, 0, 0, 0, registry.activeAlgorithm());
        }
        boolean active = run.active.get();
        long end = active ? System.currentTimeMillis() : run.endedAt;
        return new SimulationStatus(active, run.id, run.config, run.startedAt, end - run.startedAt,
                run.sent.sum(), run.errors.sum(), registry.activeAlgorithm());
    }

    public ComparisonReport lastReport() {
        return lastReport;
    }

    @PreDestroy
    void shutdown() {
        stop();
    }

    // ---------------------------------------------------------------- traffic patterns

    private void worker(Run run, String clientId, int threadIndex, long clientPhaseNanos) {
        try {
            switch (run.config.pattern()) {
                case STEADY -> steady(run, clientId, threadIndex, clientPhaseNanos);
                case BURST -> burst(run, clientId, threadIndex);
                case WINDOW_EDGE_BURST -> windowEdgeBurst(run, clientId, threadIndex);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Simulator worker for {} failed", clientId, e);
        }
    }

    /** Evenly spaced; the client's threads interleave so the client as a whole hits the target rate. */
    private void steady(Run run, String clientId, int threadIndex, long clientPhaseNanos) throws InterruptedException {
        SimulationConfig c = run.config;
        long intervalNanos = (long) (1e9 * c.threadsPerClient() / c.requestsPerSecond());
        long next = System.nanoTime() + (clientPhaseNanos % intervalNanos)
                + intervalNanos * threadIndex / c.threadsPerClient();
        while (run.active.get()) {
            sleepUntilNanos(next);
            if (!run.active.get()) {
                return;
            }
            run.send(clientId);
            next += intervalNanos;
            long now = System.nanoTime();
            if (now - next > intervalNanos) {
                next = now; // fell behind (slow responses): resync instead of firing a catch-up burst
            }
        }
    }

    /** All clients fire their bursts together on an absolute schedule. */
    private void burst(Run run, String clientId, int threadIndex) throws InterruptedException {
        SimulationConfig c = run.config;
        int share = shareOf(c.burstSize(), c.threadsPerClient(), threadIndex);
        long next = run.startedAt + 500;
        while (run.active.get()) {
            sleepUntilEpochMillis(next);
            for (int i = 0; i < share && run.active.get(); i++) {
                run.send(clientId);
            }
            next += c.burstIntervalMs();
        }
    }

    /**
     * A burst {@code edgeOffsetMs} before a fixed-window boundary and another right after it. Then one window
     * of silence, so every fixed window individually stays within the limit while any rolling window that
     * spans the boundary sees 2x.
     */
    private void windowEdgeBurst(Run run, String clientId, int threadIndex) throws InterruptedException {
        SimulationConfig c = run.config;
        long windowMs = props.fixedWindow().windowMillis();
        int share = shareOf(c.burstSize(), c.threadsPerClient(), threadIndex);
        long now = System.currentTimeMillis();
        long boundary = (Math.floorDiv(now, windowMs) + 1) * windowMs;
        if (boundary - c.edgeOffsetMs() < now + 20) {
            boundary += windowMs;
        }
        while (run.active.get()) {
            sleepUntilEpochMillis(boundary - c.edgeOffsetMs());
            for (int i = 0; i < share && run.active.get(); i++) {
                run.send(clientId);
            }
            sleepUntilEpochMillis(boundary + 1);
            for (int i = 0; i < share && run.active.get(); i++) {
                run.send(clientId);
            }
            boundary += 2 * windowMs;
        }
    }

    /** Splits a burst across a client's threads: 10 over 3 threads -> 4, 3, 3. */
    static int shareOf(int total, int threads, int index) {
        return total / threads + (index < total % threads ? 1 : 0);
    }

    // ---------------------------------------------------------------- timing helpers

    /** Coarse sleep, then spin for the last ~2 ms: Thread.sleep alone can be 15 ms late on Windows. */
    private static void sleepUntilEpochMillis(long targetMillis) throws InterruptedException {
        long remaining;
        while ((remaining = targetMillis - System.currentTimeMillis()) > 2) {
            Thread.sleep(remaining - 2);
        }
        while (System.currentTimeMillis() < targetMillis) {
            Thread.onSpinWait();
        }
    }

    private static void sleepUntilNanos(long targetNanos) throws InterruptedException {
        long remaining = targetNanos - System.nanoTime();
        if (remaining > 0) {
            Thread.sleep(remaining / 1_000_000, (int) (remaining % 1_000_000));
        }
    }

    // ---------------------------------------------------------------- comparison report

    private void sampleMemoryLoop(Run run) {
        try {
            while (run.active.get()) {
                sampleMemory(run);
                Thread.sleep(250);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Memory sampling failed", e);
        }
    }

    /** Records, per algorithm, the largest footprint any single client of this run has had so far. */
    private void sampleMemory(Run run) {
        for (RedisMemoryService.ClientMemory m : memory.usageForClientPrefix(run.clientPrefix(), 5000)) {
            run.peakBytes.merge(m.algorithm(), m.bytes(), Math::max);
            run.peakKeys.merge(m.algorithm(), (long) m.keys(), Math::max);
        }
    }

    private ComparisonReport buildReport(Run run) {
        long windowMs = props.fixedWindow().windowMillis();
        Map<Algorithm, MetricsCollector.Counts> totals = metrics.comparisonTotals();
        Map<Algorithm, Long> windows = new EnumMap<>(Algorithm.class);
        windows.put(Algorithm.TOKEN_BUCKET, windowMs);
        windows.put(Algorithm.LEAKING_BUCKET, windowMs);
        windows.put(Algorithm.FIXED_WINDOW, props.fixedWindow().windowMillis());
        windows.put(Algorithm.SLIDING_WINDOW_LOG, props.slidingWindowLog().windowMillis());
        windows.put(Algorithm.SLIDING_WINDOW_COUNTER, props.slidingWindowCounter().windowMillis());

        List<ComparisonReport.AlgorithmResult> results = new ArrayList<>();
        long attempts = 0;
        for (Algorithm a : Algorithm.values()) {
            var counts = totals.get(a);
            attempts = Math.max(attempts, counts.allowed() + counts.rejected());
            results.add(new ComparisonReport.AlgorithmResult(
                    a, a.displayName(), registry.get(a).limit(), counts.allowed(), counts.rejected(),
                    run.recorder.peakInRollingWindow(a, windows.get(a)),
                    run.peakKeys.getOrDefault(a, 0L), run.peakBytes.getOrDefault(a, 0L)));
        }
        return new ComparisonReport(run.id, run.config, run.endedAt - run.startedAt, windowMs, attempts, results);
    }

    private int port() {
        return env.getProperty("local.server.port", Integer.class, env.getProperty("server.port", Integer.class, 8081));
    }
}
