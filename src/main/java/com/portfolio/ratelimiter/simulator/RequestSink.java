package com.portfolio.ratelimiter.simulator;

/** Where simulated requests go. */
@FunctionalInterface
interface RequestSink {

    void send(String clientId) throws Exception;
}
