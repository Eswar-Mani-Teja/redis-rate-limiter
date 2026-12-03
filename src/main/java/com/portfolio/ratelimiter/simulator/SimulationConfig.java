package com.portfolio.ratelimiter.simulator;

/**
 * Simulator settings. Every field is optional in the request body; {@link #withDefaults} fills the gaps.
 *
 * @param pattern           traffic shape
 * @param mode              LIVE (HTTP through the filter) or COMPARISON (all five algorithms)
 * @param clients           number of distinct client ids
 * @param threadsPerClient  concurrent virtual threads per client
 * @param requestsPerSecond STEADY: target rate per client
 * @param burstSize         BURST / WINDOW_EDGE_BURST: requests per burst per client
 * @param burstIntervalMs   BURST: pause between bursts
 * @param edgeOffsetMs      WINDOW_EDGE_BURST: how far before the boundary the first burst starts
 * @param durationSeconds   auto-stop after this many seconds; 0 = run until stopped
 */
public record SimulationConfig(
        TrafficPattern pattern,
        SimulationMode mode,
        Integer clients,
        Integer threadsPerClient,
        Double requestsPerSecond,
        Integer burstSize,
        Long burstIntervalMs,
        Long edgeOffsetMs,
        Integer durationSeconds) {

    public static SimulationConfig empty() {
        return new SimulationConfig(null, null, null, null, null, null, null, null, null);
    }

    public SimulationConfig withMode(SimulationMode newMode) {
        return new SimulationConfig(pattern, newMode, clients, threadsPerClient, requestsPerSecond, burstSize,
                burstIntervalMs, edgeOffsetMs, durationSeconds);
    }

    public SimulationConfig withPatternIfMissing(TrafficPattern fallback) {
        return pattern != null ? this : new SimulationConfig(fallback, mode, clients, threadsPerClient,
                requestsPerSecond, burstSize, burstIntervalMs, edgeOffsetMs, durationSeconds);
    }

    /** Fills defaults relative to the configured limit and validates ranges. */
    public SimulationConfig withDefaults(long limit) {
        TrafficPattern p = pattern != null ? pattern : TrafficPattern.STEADY;
        SimulationMode m = mode != null ? mode : SimulationMode.LIVE;
        int defaultBurst = (int) (p == TrafficPattern.WINDOW_EDGE_BURST ? limit : 2 * limit);
        SimulationConfig c = new SimulationConfig(
                p,
                m,
                clients != null ? clients : 5,
                threadsPerClient != null ? threadsPerClient : 2,
                requestsPerSecond != null ? requestsPerSecond : 1.5 * limit,
                burstSize != null ? burstSize : defaultBurst,
                burstIntervalMs != null ? burstIntervalMs : 2000L,
                edgeOffsetMs != null ? edgeOffsetMs : 300L,
                durationSeconds != null ? durationSeconds : (m == SimulationMode.COMPARISON ? 20 : 0));
        c.validate();
        return c;
    }

    private void validate() {
        require(clients >= 1 && clients <= 200, "clients must be 1..200");
        require(threadsPerClient >= 1 && threadsPerClient <= 50, "threadsPerClient must be 1..50");
        require(requestsPerSecond > 0 && requestsPerSecond <= 2000, "requestsPerSecond must be (0, 2000]");
        require(burstSize >= 1 && burstSize <= 1000, "burstSize must be 1..1000");
        require(burstIntervalMs >= 10, "burstIntervalMs must be >= 10");
        require(edgeOffsetMs >= 1, "edgeOffsetMs must be >= 1");
        require(durationSeconds >= 0 && durationSeconds <= 3600, "durationSeconds must be 0..3600");
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }
}
