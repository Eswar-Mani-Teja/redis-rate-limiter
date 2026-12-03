package com.portfolio.ratelimiter.web;

import com.portfolio.ratelimiter.config.RateLimiterProperties;
import com.portfolio.ratelimiter.core.RateLimiterRegistry;
import com.portfolio.ratelimiter.metrics.MetricsCollector;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebConfig {

    public static final String RATE_LIMITED_PATH = "/api/resource";

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilter(RateLimiterRegistry registry,
                                                                    MetricsCollector metrics,
                                                                    RateLimiterProperties props) {
        FilterRegistrationBean<RateLimitFilter> bean =
                new FilterRegistrationBean<>(new RateLimitFilter(registry, metrics, props.failOpen()));
        bean.addUrlPatterns(RATE_LIMITED_PATH);
        bean.setName("rateLimitFilter");
        return bean;
    }
}
