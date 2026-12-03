package com.portfolio.ratelimiter.metrics;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.core.TimeSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

/**
 * Read-only view of one client's rate-limit state, as the dashboard's "live state" panel draws it. Values are
 * projected to <em>now</em> (e.g. tokens refilled since the last request) using the same maths as the Lua
 * scripts, but nothing is written: inspecting never consumes a permit.
 */
@Service
public class StateInspector {

    private final StringRedisTemplate redis;
    private final RateLimiterProperties props;
    private final RateLimiterRegistry registry;
    private final TimeSource time;

    public StateInspector(StringRedisTemplate redis, RateLimiterProperties props, RateLimiterRegistry registry,
                          TimeSource time) {
        this.redis = redis;
        this.props = props;
        this.registry = registry;
        this.time = time;
    }

    public Map<String, Object> inspect(Algorithm algorithm, String clientId) {
        long now = time.nowMillis();
        String base = props.keyPrefix() + ":" + algorithm.slug() + ":" + clientId;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("algorithm", algorithm);
        out.put("clientId", clientId);
        out.put("now", now);
        out.put("limit", registry.get(algorithm).limit());

        switch (algorithm) {
            case TOKEN_BUCKET -> {
                var c = props.tokenBucket();
                double perMs = c.refillRatePerSecond() / 1000.0;
                List<Object> v = redis.opsForHash().multiGet(base, List.<Object>of("tokens", "ts"));
                Double stored = toDouble(v.get(0));
                Double ts = toDouble(v.get(1));
                boolean exists = stored != null && ts != null;
                double tokens = exists
                        ? Math.min(c.capacity(), stored + Math.max(0, now - ts) * perMs)
                        : c.capacity();
                out.put("key", base);
                out.put("exists", exists);
                out.put("tokens", round2(tokens));
                out.put("capacity", c.capacity());
                out.put("refillRatePerSecond", c.refillRatePerSecond());
                out.put("msUntilFull", (long) Math.ceil((c.capacity() - tokens) / perMs));
                out.put("msUntilNextToken", tokens >= 1 ? 0 : (long) Math.ceil((1 - tokens) / perMs));
            }
            case LEAKING_BUCKET -> {
                var c = props.leakingBucket();
                double perMs = c.leakRatePerSecond() / 1000.0;
                List<Object> v = redis.opsForHash().multiGet(base, List.<Object>of("level", "ts"));
                Double stored = toDouble(v.get(0));
                Double ts = toDouble(v.get(1));
                boolean exists = stored != null && ts != null;
                double level = exists ? Math.max(0, stored - Math.max(0, now - ts) * perMs) : 0;
                out.put("key", base);
                out.put("exists", exists);
                out.put("level", round2(level));
                out.put("capacity", c.capacity());
                out.put("leakRatePerSecond", c.leakRatePerSecond());
                out.put("queueDelayMs", (long) Math.ceil(level / perMs));
                out.put("msUntilEmpty", (long) Math.ceil(level / perMs));
            }
            case FIXED_WINDOW -> {
                long w = props.fixedWindow().windowMillis();
                long idx = Math.floorDiv(now, w);
                String key = base + ":" + idx;
                out.put("key", key);
                out.put("count", toLong(redis.opsForValue().get(key)));
                out.put("windowMs", w);
                out.put("elapsedMs", now - idx * w);
                out.put("msUntilReset", (idx + 1) * w - now);
            }
            case SLIDING_WINDOW_LOG -> {
                var c = props.slidingWindowLog();
                long w = c.windowMillis();
                Set<ZSetOperations.TypedTuple<String>> entries =
                        redis.opsForZSet().rangeByScoreWithScores(base, now - w + 1, Double.MAX_VALUE);
                List<Long> ages = new ArrayList<>();
                if (entries != null) {
                    for (ZSetOperations.TypedTuple<String> e : entries) {
                        if (e.getScore() != null) {
                            ages.add(Math.max(0, now - e.getScore().longValue()));
                        }
                    }
                }
                out.put("key", base);
                out.put("count", ages.size());
                out.put("entryAgesMs", ages); // oldest first
                out.put("windowMs", w);
                out.put("logRejected", c.logRejected());
                out.put("msUntilOldestExpires", ages.isEmpty() ? 0 : w - ages.get(0));
            }
            case SLIDING_WINDOW_COUNTER -> {
                long w = props.slidingWindowCounter().windowMillis();
                long idx = Math.floorDiv(now, w);
                long elapsed = now - idx * w;
                long curr = toLong(redis.opsForValue().get(base + ":" + idx));
                long prev = toLong(redis.opsForValue().get(base + ":" + (idx - 1)));
                double weight = (double) (w - elapsed) / w;
                out.put("key", base + ":" + idx);
                out.put("current", curr);
                out.put("previous", prev);
                out.put("previousWeight", round2(weight));
                out.put("estimate", round2(prev * weight + curr));
                out.put("windowMs", w);
                out.put("elapsedMs", elapsed);
            }
        }
        return out;
    }

    private static Double toDouble(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long toLong(String s) {
        if (s == null) {
            return 0;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double round2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }
}
