package com.portfolio.ratelimiter.core;

import java.util.Arrays;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Shared plumbing: loads the algorithm's Lua script once and runs it with EVALSHA (Spring falls
 * back to EVAL on NOSCRIPT). Every script returns {@code {allowed, remaining, retryAfterMs[, queueDelayMs]}}.
 */
public abstract class AbstractLuaRateLimiter implements RateLimiter {

    protected final StringRedisTemplate redis;
    protected final TimeSource timeSource;
    private final String keyPrefix;
    @SuppressWarnings("rawtypes")
    private final RedisScript<List> script;

    protected AbstractLuaRateLimiter(StringRedisTemplate redis, TimeSource timeSource,
                                     String keyPrefix, String scriptName) {
        this.redis = redis;
        this.timeSource = timeSource;
        this.keyPrefix = keyPrefix;
        this.script = RedisScript.of(new ClassPathResource("scripts/" + scriptName), List.class);
    }

    @Override
    public final RateLimitResult tryAcquire(String clientId) {
        return tryAcquire(clientId, timeSource.nowMillis());
    }

    /** {@code <prefix>:<algorithm-slug>:<clientId>} */
    protected String baseKey(String clientId) {
        return keyPrefix + ":" + algorithm().slug() + ":" + clientId;
    }

    /** Runs the script; all arguments are passed as strings (the template uses a String serializer). */
    protected RateLimitResult run(List<String> keys, Object... args) {
        String[] argv = Arrays.stream(args).map(String::valueOf).toArray(String[]::new);
        @SuppressWarnings("unchecked")
        List<Long> reply = (List<Long>) redis.execute(script, keys, (Object[]) argv);
        if (reply == null || reply.size() < 3) {
            throw new IllegalStateException("Unexpected reply from " + algorithm() + " script: " + reply);
        }
        long queueDelay = reply.size() > 3 ? reply.get(3) : 0L;
        return new RateLimitResult(algorithm(), reply.get(0) == 1L, limit(),
                Math.max(0, reply.get(1)), Math.max(0, reply.get(2)), queueDelay);
    }
}
