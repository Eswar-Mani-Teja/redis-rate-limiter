package com.portfolio.ratelimiter.simulator;

public enum TrafficPattern {
    /** Evenly spaced requests at {@code requestsPerSecond} per client. */
    STEADY,
    /** {@code burstSize} back-to-back requests per client every {@code burstIntervalMs}, idle in between. */
    BURST,
    /**
     * {@code burstSize} requests {@code edgeOffsetMs} before a fixed-window boundary and another
     * {@code burstSize} right after it, repeated every second window. The worst case for fixed windows.
     */
    WINDOW_EDGE_BURST
}
