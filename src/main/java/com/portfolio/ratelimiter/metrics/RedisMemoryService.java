package com.portfolio.ratelimiter.metrics;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.Algorithm;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Measures how much Redis memory each client's rate-limit state costs, per algorithm, using SCAN (never
 * KEYS) and MEMORY USAGE. A client can own several keys (e.g. the two counters of the sliding window
 * counter), so usage is summed per (algorithm, client).
 */
@Service
public class RedisMemoryService {

    public record ClientMemory(Algorithm algorithm, String clientId, int keys, long bytes) {
    }

    private static final int BATCH = 200;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> MEMORY_USAGE =
            RedisScript.of(new ClassPathResource("scripts/memory_usage.lua"), List.class);

    private final StringRedisTemplate redis;
    private final String keyPrefix;

    public RedisMemoryService(StringRedisTemplate redis, RateLimiterProperties props) {
        this.redis = redis;
        this.keyPrefix = props.keyPrefix() + ":";
    }

    /** All rate-limiter keys, grouped per (algorithm, client), largest first. */
    public List<ClientMemory> usageByClient(int maxKeys) {
        return usageByClient(keyPrefix + "*", maxKeys);
    }

    /** Keys of one comparison run: {@code <prefix>:<algo>:<clientPrefix>*}. */
    public List<ClientMemory> usageForClientPrefix(String clientPrefix, int maxKeys) {
        return usageByClient(keyPrefix + "*:" + clientPrefix + "*", maxKeys);
    }

    @SuppressWarnings("unchecked")
    private List<ClientMemory> usageByClient(String matchPattern, int maxKeys) {
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(matchPattern).count(1000).build())) {
            while (cursor.hasNext() && keys.size() < maxKeys) {
                keys.add(cursor.next());
            }
        }

        Map<String, long[]> grouped = new LinkedHashMap<>(); // "slug|client" -> {keys, bytes}
        for (int from = 0; from < keys.size(); from += BATCH) {
            List<String> batch = keys.subList(from, Math.min(keys.size(), from + BATCH));
            List<Long> sizes = (List<Long>) redis.execute(MEMORY_USAGE, batch);
            if (sizes == null) {
                continue;
            }
            for (int i = 0; i < batch.size(); i++) {
                String[] parts = batch.get(i).substring(keyPrefix.length()).split(":");
                if (parts.length < 2) {
                    continue;
                }
                long[] acc = grouped.computeIfAbsent(parts[0] + "|" + parts[1], k -> new long[2]);
                acc[0]++;
                acc[1] += i < sizes.size() && sizes.get(i) != null ? sizes.get(i) : 0;
            }
        }

        List<ClientMemory> out = new ArrayList<>();
        grouped.forEach((k, v) -> {
            int sep = k.indexOf('|');
            Algorithm algorithm = Algorithm.fromSlug(k.substring(0, sep));
            if (algorithm != null && v[1] > 0) {
                out.add(new ClientMemory(algorithm, k.substring(sep + 1), (int) v[0], v[1]));
            }
        });
        out.sort(Comparator.comparingLong(ClientMemory::bytes).reversed());
        return out;
    }
}
