package com.portfolio.ratelimiter.web;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.Algorithm;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read or switch the active algorithm at runtime. */
@RestController
@RequestMapping("/api/algorithm")
public class AlgorithmController {

    public record AlgorithmInfo(Algorithm id, String name, long limit) {
    }

    public record AlgorithmState(Algorithm active, List<AlgorithmInfo> available, RateLimiterProperties config) {
    }

    public record SwitchRequest(@NotNull Algorithm algorithm) {
    }

    private final RateLimiterRegistry registry;
    private final RateLimiterProperties props;

    public AlgorithmController(RateLimiterRegistry registry, RateLimiterProperties props) {
        this.registry = registry;
        this.props = props;
    }

    @GetMapping
    public AlgorithmState get() {
        List<AlgorithmInfo> available = Arrays.stream(Algorithm.values())
                .map(a -> new AlgorithmInfo(a, a.displayName(), registry.get(a).limit()))
                .toList();
        return new AlgorithmState(registry.activeAlgorithm(), available, props);
    }

    @PutMapping
    public AlgorithmState set(@RequestBody @jakarta.validation.Valid SwitchRequest request) {
        registry.setActive(request.algorithm());
        return get();
    }
}
