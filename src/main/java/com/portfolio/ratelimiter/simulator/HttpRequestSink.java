package com.portfolio.ratelimiter.simulator;

import com.portfolio.ratelimiter.web.RateLimitFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Sends a real GET /api/resource; the servlet filter makes (and records) the decision. */
final class HttpRequestSink implements RequestSink {

    private final HttpClient http;
    private final URI target;

    HttpRequestSink(HttpClient http, URI target) {
        this.http = http;
        this.target = target;
    }

    @Override
    public void send(String clientId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(target)
                .header(RateLimitFilter.CLIENT_ID_HEADER, clientId)
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        http.send(request, HttpResponse.BodyHandlers.discarding());
    }
}
