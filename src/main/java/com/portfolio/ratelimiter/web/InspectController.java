package com.portfolio.ratelimiter.web;

import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.metrics.StateInspector;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only peek at a client's rate-limit state in Redis (does not consume a permit). */
@RestController
public class InspectController {

    private final StateInspector inspector;
    private final RateLimiterRegistry registry;

    public InspectController(StateInspector inspector, RateLimiterRegistry registry) {
        this.inspector = inspector;
        this.registry = registry;
    }

    /** {@code GET /api/inspect?clientId=client-1[&algorithm=FIXED_WINDOW]}, defaults to the active algorithm. */
    @GetMapping("/api/inspect")
    public Map<String, Object> inspect(@RequestParam String clientId,
                                       @RequestParam(required = false) Algorithm algorithm) {
        if (!RateLimitFilter.isValidClientId(clientId)) {
            throw new IllegalArgumentException("invalid clientId (1-64 chars: letters, digits, _ . -)");
        }
        return inspector.inspect(algorithm != null ? algorithm : registry.activeAlgorithm(), clientId);
    }
}
