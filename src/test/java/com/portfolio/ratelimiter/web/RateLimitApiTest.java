package com.portfolio.ratelimiter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** End-to-end through the servlet filter, against local Redis DB 15. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RateLimitApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    RateLimiterRegistry registry;

    @BeforeEach
    void flush() {
        redis.execute((RedisCallback<Void>) c -> {
            c.serverCommands().flushDb();
            return null;
        });
    }

    @ParameterizedTest
    @EnumSource(Algorithm.class)
    void returns429WithHeadersOnceTheLimitIsReached(Algorithm algorithm) throws Exception {
        registry.setActive(algorithm);
        String client = "api-" + algorithm.slug();
        // Real clock here, so refills / window rolls can admit a few extra: exact counts are covered
        // by the frozen-clock tests. This test checks the HTTP contract of a rejection.
        int ok = 0;
        MvcResult rejected = null;
        for (int i = 0; i < 100 && rejected == null; i++) {
            MvcResult r = mvc.perform(get("/api/resource").header("X-Client-Id", client)).andReturn();
            if (r.getResponse().getStatus() == 200) {
                ok++;
            } else {
                rejected = r;
            }
        }
        assertThat(ok).isGreaterThanOrEqualTo(10);
        assertThat(rejected).as("a 429 within 100 requests").isNotNull();
        assertThat(rejected.getResponse().getStatus()).isEqualTo(429);
        assertThat(rejected.getResponse().getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(rejected.getResponse().getHeader("X-RateLimit-Algorithm")).isEqualTo(algorithm.name());
        assertThat(Long.parseLong(rejected.getResponse().getHeader("Retry-After"))).isGreaterThanOrEqualTo(1);
        assertThat(rejected.getResponse().getContentAsString()).contains("rate limit exceeded");
    }

    @Test
    void allowedResponsesCarryRemainingHeader() throws Exception {
        registry.setActive(Algorithm.FIXED_WINDOW);
        mvc.perform(get("/api/resource").header("X-Client-Id", "headers-client"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-RateLimit-Remaining"))
                .andExpect(header().string("X-RateLimit-Limit", "10"));
    }

    @Test
    void inspectShowsStateWithoutConsumingPermits() throws Exception {
        registry.setActive(Algorithm.SLIDING_WINDOW_LOG);
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/resource").header("X-Client-Id", "inspect-client")).andExpect(status().isOk());
        }
        for (int i = 0; i < 5; i++) { // inspecting repeatedly must not add log entries
            mvc.perform(get("/api/inspect").param("clientId", "inspect-client"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.algorithm").value("SLIDING_WINDOW_LOG"))
                    .andExpect(jsonPath("$.count").value(3))
                    .andExpect(jsonPath("$.limit").value(10));
        }
        mvc.perform(get("/api/inspect").param("clientId", "nobody").param("algorithm", "TOKEN_BUCKET"))
                .andExpect(jsonPath("$.exists").value(false))
                .andExpect(jsonPath("$.tokens").value(10.0));
        mvc.perform(get("/api/inspect").param("clientId", "bad:id")).andExpect(status().isBadRequest());
    }

    @Test
    void rejectsMissingOrUnsafeClientId() throws Exception {
        mvc.perform(get("/api/resource")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/resource").header("X-Client-Id", "evil:*")).andExpect(status().isBadRequest());
    }

    @Test
    void switchesAlgorithmAtRuntime() throws Exception {
        mvc.perform(put("/api/algorithm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"algorithm\":\"SLIDING_WINDOW_COUNTER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value("SLIDING_WINDOW_COUNTER"));

        mvc.perform(get("/api/resource").header("X-Client-Id", "switch-client"))
                .andExpect(header().string("X-RateLimit-Algorithm", "SLIDING_WINDOW_COUNTER"));
    }
}
