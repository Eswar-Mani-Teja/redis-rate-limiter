package com.portfolio.ratelimiter.codetour;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Guards the dashboard's Code tour against drift: every anchor must still exist exactly once. */
class CodeTourTest {

    @Test
    void everyStopResolvesToRealCode() throws Exception {
        CodeTour tour = new CodeTour(new ObjectMapper()); // throws if an anchor is missing or ambiguous, an excerpt overruns, or a label is missing

        assertThat(tour.stops()).isNotEmpty();
        // the request walkthrough numbers its stops 1..n, matching the badges in the System design diagram
        assertThat(tour.stops().stream().filter(s -> s.step() != null).map(CodeTour.Stop::step))
                .containsExactly(1, 2, 3, 4, 5, 6, 7);
        tour.stops().forEach(stop -> {
            assertThat(stop.excerpts()).as(stop.id()).isNotEmpty();
            stop.excerpts().forEach(e -> {
                assertThat(e.code()).as(stop.id() + " " + e.file()).isNotEmpty();
            });
        });
    }
}
