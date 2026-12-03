package com.portfolio.ratelimiter.core;

/** Millisecond clock, abstracted so tests can control time. */
@FunctionalInterface
public interface TimeSource {

    long nowMillis();

    static TimeSource system() {
        return System::currentTimeMillis;
    }
}
