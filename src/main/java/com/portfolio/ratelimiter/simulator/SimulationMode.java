package com.portfolio.ratelimiter.simulator;

public enum SimulationMode {
    /** Real HTTP requests to GET /api/resource, limited by the active algorithm via the servlet filter. */
    LIVE,
    /**
     * Every simulated request is checked against all five algorithms at the same instant (directly, not over
     * HTTP, so they see an identical timeline). Each algorithm keeps its own keys.
     */
    COMPARISON
}
