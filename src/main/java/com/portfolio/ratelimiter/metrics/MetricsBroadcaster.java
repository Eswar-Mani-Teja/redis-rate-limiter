package com.portfolio.ratelimiter.metrics;

import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.simulator.LoadSimulator;
import com.portfolio.ratelimiter.simulator.SimulationStatus;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Pushes per-second metrics (every 1 s) and Redis memory usage (every 2 s) to all dashboard tabs over SSE. */
@Component
public class MetricsBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(MetricsBroadcaster.class);
    private static final int MAX_KEYS_SCANNED = 5000;
    private static final int TOP_CLIENTS = 30;

    public record MetricsEvent(
            long timestamp,
            Algorithm activeAlgorithm,
            MetricsCollector.Counts live,
            Map<Algorithm, MetricsCollector.Counts> comparison,
            Map<Algorithm, MetricsCollector.Counts> comparisonTotals,
            SimulationStatus simulator) {
    }

    public record AlgorithmMemory(Algorithm algorithm, int clients, long totalBytes, long avgBytesPerClient,
                                  long maxBytesPerClient, double avgKeysPerClient) {
    }

    /** The most recent non-empty measurement of an algorithm, kept after its keys expire. */
    public record LastSeen(AlgorithmMemory memory, long measuredAt) {
    }

    /**
     * @param byAlgorithm what is in Redis right now (zeros once idle clients' keys have expired)
     * @param lastSeen    per algorithm, the last time it had keys, so the dashboard has something to show at rest
     */
    public record MemoryEvent(long timestamp, List<RedisMemoryService.ClientMemory> topClients,
                              List<AlgorithmMemory> byAlgorithm, Map<Algorithm, LastSeen> lastSeen, String error) {
    }

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final Map<Algorithm, LastSeen> lastSeen = new java.util.concurrent.ConcurrentHashMap<>();
    private final MetricsCollector metrics;
    private final RedisMemoryService memory;
    private final RateLimiterRegistry registry;
    private final LoadSimulator simulator;

    public MetricsBroadcaster(MetricsCollector metrics, RedisMemoryService memory, RateLimiterRegistry registry,
                              LoadSimulator simulator) {
        this.metrics = metrics;
        this.memory = memory;
        this.registry = registry;
        this.simulator = simulator;
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L); // 0 = no timeout
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        return emitter;
    }

    @Scheduled(fixedRate = 1000)
    public void publishMetrics() {
        // Always drain, so a second with no listeners doesn't leak into the next one.
        MetricsCollector.SecondSnapshot second = metrics.drainSecond();
        if (emitters.isEmpty()) {
            return;
        }
        send("metrics", new MetricsEvent(System.currentTimeMillis(), registry.activeAlgorithm(), second.live(),
                second.comparison(), metrics.comparisonTotals(), simulator.status()));
    }

    @Scheduled(fixedRate = 2000, initialDelay = 1000)
    public void publishMemory() {
        if (emitters.isEmpty()) {
            return;
        }
        try {
            List<RedisMemoryService.ClientMemory> all = memory.usageByClient(MAX_KEYS_SCANNED);
            Map<Algorithm, long[]> agg = new EnumMap<>(Algorithm.class); // {clients, total, max, keys}
            for (RedisMemoryService.ClientMemory m : all) {
                long[] a = agg.computeIfAbsent(m.algorithm(), k -> new long[4]);
                a[0]++;
                a[1] += m.bytes();
                a[2] = Math.max(a[2], m.bytes());
                a[3] += m.keys();
            }
            long now = System.currentTimeMillis();
            // While traffic is flowing, every scan is representative. Once it stops, keys expire one by one and the
            // last scans see half-gone state (e.g. a sliding counter with only 1 of its 2 keys), so don't let those
            // overwrite a reading taken under load.
            boolean underLoad = simulator.status().running();
            List<AlgorithmMemory> byAlgorithm = new ArrayList<>();
            for (Algorithm alg : Algorithm.values()) {
                long[] a = agg.getOrDefault(alg, new long[4]);
                AlgorithmMemory am = new AlgorithmMemory(alg, (int) a[0], a[1], a[0] == 0 ? 0 : a[1] / a[0], a[2],
                        a[0] == 0 ? 0 : Math.round(10.0 * a[3] / a[0]) / 10.0);
                byAlgorithm.add(am);
                LastSeen previous = lastSeen.get(alg);
                if (a[0] > 0 && (underLoad || previous == null || now - previous.measuredAt() > 30_000)) {
                    lastSeen.put(alg, new LastSeen(am, now));
                }
            }
            List<RedisMemoryService.ClientMemory> top = all.subList(0, Math.min(TOP_CLIENTS, all.size()));
            send("memory", new MemoryEvent(now, List.copyOf(top), byAlgorithm, Map.copyOf(lastSeen), null));
        } catch (DataAccessException e) {
            log.debug("Memory scan failed", e);
            send("memory", new MemoryEvent(System.currentTimeMillis(), List.of(), List.of(), Map.copyOf(lastSeen),
                    "Redis unavailable: " + e.getMostSpecificCause().getMessage()));
        }
    }

    private void send(String name, Object payload) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter); // browser tab closed
            }
        }
    }
}
