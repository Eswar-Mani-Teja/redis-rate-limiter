package com.portfolio.ratelimiter.simulator;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.portfolio.ratelimiter.core.Algorithm;
import java.util.List;
import java.util.Locale;

/**
 * Result of a COMPARISON run: how many requests each algorithm admitted, how close it stayed to the limit in
 * the worst rolling window, and how much Redis memory one client's state cost at its peak.
 */
public record ComparisonReport(
        String runId,
        SimulationConfig config,
        long durationMs,
        long windowMs,
        long attemptsPerAlgorithm,
        List<AlgorithmResult> algorithms) {

    /**
     * @param peakInWindow     most requests one client got through in any rolling window (the limit is the target)
     * @param peakKeysPerClient most Redis keys one client held at once
     * @param peakBytesPerClient most Redis memory (MEMORY USAGE, summed over its keys) one client held at once
     */
    public record AlgorithmResult(
            Algorithm algorithm,
            String name,
            long limit,
            long allowed,
            long rejected,
            long peakInWindow,
            long peakKeysPerClient,
            long peakBytesPerClient) {

        @JsonProperty
        public double allowedPercent() {
            long total = allowed + rejected;
            return total == 0 ? 0 : 100.0 * allowed / total;
        }

        @JsonProperty
        public double peakVsLimit() {
            return limit == 0 ? 0 : (double) peakInWindow / limit;
        }
    }

    /** Markdown table, ready to paste into the README. */
    @JsonProperty
    public String markdown() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "Pattern %s, %d clients x %d threads, %.1f s, window %d ms, %d attempts per algorithm.\n\n",
                config.pattern(), config.clients(), config.threadsPerClient(), durationMs / 1000.0, windowMs,
                attemptsPerAlgorithm));
        sb.append("| Algorithm | Allowed | Rejected | Allowed % | Peak in any rolling window (limit) "
                + "| Peak / limit | Keys per client | Bytes per client |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for (AlgorithmResult r : algorithms) {
            sb.append(String.format(Locale.ROOT, "| %s | %d | %d | %.1f%% | %d (%d) | %.2fx | %d | %d |\n",
                    r.name(), r.allowed(), r.rejected(), r.allowedPercent(), r.peakInWindow(), r.limit(),
                    r.peakVsLimit(), r.peakKeysPerClient(), r.peakBytesPerClient()));
        }
        return sb.toString();
    }
}
