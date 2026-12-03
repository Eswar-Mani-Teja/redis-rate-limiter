package com.portfolio.ratelimiter.core;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Holds every limiter and which one is currently active. Switching is a single atomic reference swap. */
public class RateLimiterRegistry {

    private final Map<Algorithm, RateLimiter> limiters;
    private final AtomicReference<Algorithm> active;

    public RateLimiterRegistry(List<RateLimiter> all, Algorithm initial) {
        EnumMap<Algorithm, RateLimiter> map = new EnumMap<>(Algorithm.class);
        all.forEach(l -> map.put(l.algorithm(), l));
        for (Algorithm a : Algorithm.values()) {
            if (!map.containsKey(a)) {
                throw new IllegalArgumentException("No limiter registered for " + a);
            }
        }
        this.limiters = Collections.unmodifiableMap(map);
        this.active = new AtomicReference<>(initial);
    }

    public RateLimiter active() {
        return limiters.get(active.get());
    }

    public Algorithm activeAlgorithm() {
        return active.get();
    }

    public void setActive(Algorithm algorithm) {
        active.set(algorithm);
    }

    public RateLimiter get(Algorithm algorithm) {
        return limiters.get(algorithm);
    }

    public Collection<RateLimiter> all() {
        return limiters.values();
    }
}
