package com.portfolio.ratelimiter.config;

import com.portfolio.ratelimiter.core.RateLimiterFactory;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.core.TimeSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration
public class RateLimiterConfig {

    @Bean
    public TimeSource timeSource() {
        return TimeSource.system();
    }

    @Bean
    public RateLimiterRegistry rateLimiterRegistry(StringRedisTemplate redis, TimeSource timeSource,
                                                   RateLimiterProperties props) {
        return new RateLimiterRegistry(RateLimiterFactory.createAll(redis, timeSource, props),
                props.defaultAlgorithm());
    }
}
