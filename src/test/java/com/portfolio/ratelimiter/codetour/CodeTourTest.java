package com.portfolio.ratelimiter.codetour;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Guards the dashboard's Code tour against drift: every anchor must still exist exactly once. */
class CodeTourTest {

    @Test
    void everyStopResolvesToRealCode() throws Exception {
        CodeTour tour = new CodeTour(new ObjectMapper()); // throws if an anchor is missing or ambiguous, or an excerpt overruns

        assertThat(tour.stops()).isNotEmpty();
        tour.stops().forEach(stop -> {
            assertThat(stop.excerpts()).as(stop.id()).isNotEmpty();
            stop.excerpts().forEach(e -> {
                assertThat(e.code()).as(stop.id() + " " + e.file()).isNotEmpty();
            });
        });
    }
}
