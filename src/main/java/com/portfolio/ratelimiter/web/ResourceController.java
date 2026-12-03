package com.portfolio.ratelimiter.web;

import java.time.Instant;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The protected resource. Only reachable when {@link RateLimitFilter} lets the request through. */
@RestController
public class ResourceController {

    @GetMapping(WebConfig.RATE_LIMITED_PATH)
    public Map<String, Object> resource(@RequestHeader(RateLimitFilter.CLIENT_ID_HEADER) String clientId) {
        return Map.of("message", "Hello, " + clientId, "timestamp", Instant.now().toString());
    }
}
