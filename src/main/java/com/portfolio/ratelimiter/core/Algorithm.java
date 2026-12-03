package com.portfolio.ratelimiter.core;

/**
 * The five supported rate-limiting algorithms. The slug is used in Redis key names
 * ({@code <prefix>:<slug>:<clientId>[:<window>]}).
 */
public enum Algorithm {
    TOKEN_BUCKET("token-bucket", "Token bucket"),
    LEAKING_BUCKET("leaking-bucket", "Leaking bucket"),
    FIXED_WINDOW("fixed-window", "Fixed window counter"),
    SLIDING_WINDOW_LOG("sliding-log", "Sliding window log"),
    SLIDING_WINDOW_COUNTER("sliding-counter", "Sliding window counter");

    private final String slug;
    private final String displayName;

    Algorithm(String slug, String displayName) {
        this.slug = slug;
        this.displayName = displayName;
    }

    public String slug() {
        return slug;
    }

    public String displayName() {
        return displayName;
    }

    public static Algorithm fromSlug(String slug) {
        for (Algorithm a : values()) {
            if (a.slug.equals(slug)) {
                return a;
            }
        }
        return null;
    }
}
