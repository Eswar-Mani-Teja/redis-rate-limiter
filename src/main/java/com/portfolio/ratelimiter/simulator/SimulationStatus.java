package com.portfolio.ratelimiter.simulator;

import com.portfolio.ratelimiter.core.Algorithm;

public record SimulationStatus(
        boolean running,
        String runId,
        SimulationConfig config,
        long startedAt,
        long elapsedMs,
        long sent,
        long errors,
        Algorithm activeAlgorithm) {
}
