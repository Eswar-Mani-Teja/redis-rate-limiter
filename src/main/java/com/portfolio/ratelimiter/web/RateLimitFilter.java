package com.portfolio.ratelimiter.web;

import com.portfolio.ratelimiter.core.RateLimitResult;
import com.portfolio.ratelimiter.core.RateLimiter;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.metrics.MetricsCollector;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rate-limits GET requests per client, identified by the {@code X-Client-Id} header. Registered for
 * {@code /api/resource} only (see {@link WebConfig}).
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String CLIENT_ID_HEADER = "X-Client-Id";
    /** Client ids become part of Redis keys, so keep them to a safe alphabet (no ':' or '*'). */
    private static final Pattern VALID_CLIENT_ID = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimiterRegistry registry;
    private final MetricsCollector metrics;
    private final boolean failOpen;

    public RateLimitFilter(RateLimiterRegistry registry, MetricsCollector metrics, boolean failOpen) {
        this.registry = registry;
        this.metrics = metrics;
        this.failOpen = failOpen;
    }

    public static boolean isValidClientId(String clientId) {
        return clientId != null && VALID_CLIENT_ID.matcher(clientId).matches();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String clientId = request.getHeader(CLIENT_ID_HEADER);
        if (!isValidClientId(clientId)) {
            writeJson(response, HttpStatus.BAD_REQUEST,
                    "{\"error\":\"missing or invalid X-Client-Id header (1-64 chars: letters, digits, _ . -)\"}");
            return;
        }

        RateLimiter limiter = registry.active();
        RateLimitResult result;
        try {
            result = limiter.tryAcquire(clientId);
        } catch (DataAccessException e) {
            log.warn("Rate limiter unavailable ({}), failing {}", e.getMessage(), failOpen ? "open" : "closed");
            response.setHeader("X-RateLimit-Status", "degraded");
            if (failOpen) {
                chain.doFilter(request, response);
            } else {
                writeJson(response, HttpStatus.SERVICE_UNAVAILABLE, "{\"error\":\"rate limiter unavailable\"}");
            }
            return;
        }

        metrics.recordLive(result.allowed());
        response.setHeader("X-RateLimit-Algorithm", result.algorithm().name());
        response.setHeader("X-RateLimit-Limit", Long.toString(result.limit()));
        response.setHeader("X-RateLimit-Remaining", Long.toString(result.remaining()));

        if (result.allowed()) {
            if (result.queueDelayMillis() > 0) {
                response.setHeader("X-RateLimit-Queue-Delay-Ms", Long.toString(result.queueDelayMillis()));
            }
            chain.doFilter(request, response);
            return;
        }

        response.setHeader("Retry-After", Long.toString(result.retryAfterSeconds()));
        response.setHeader("X-RateLimit-Retry-After-Ms", Long.toString(result.retryAfterMillis()));
        writeJson(response, HttpStatus.TOO_MANY_REQUESTS,
                "{\"error\":\"rate limit exceeded\",\"algorithm\":\"" + result.algorithm().name()
                        + "\",\"retryAfterMs\":" + result.retryAfterMillis() + "}");
    }

    private static void writeJson(HttpServletResponse response, HttpStatus status, String body) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(body);
    }
}
