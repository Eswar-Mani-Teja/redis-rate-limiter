package com.portfolio.ratelimiter.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.ratelimiter.core.Algorithm;
import org.junit.jupiter.api.Test;

/** Pure-Java simulator logic; no Redis needed. */
class SimulatorLogicTest {

    @Test
    void burstIsSplitEvenlyAcrossThreads() {
        assertThat(LoadSimulator.shareOf(10, 3, 0)).isEqualTo(4);
        assertThat(LoadSimulator.shareOf(10, 3, 1)).isEqualTo(3);
        assertThat(LoadSimulator.shareOf(10, 3, 2)).isEqualTo(3);
        assertThat(LoadSimulator.shareOf(2, 4, 3)).isZero();
    }

    @Test
    void peakInRollingWindowFindsTheWindowEdgeDoubleBurst() {
        ComparisonRecorder recorder = new ComparisonRecorder();
        // 10 just before a boundary, 10 just after: 20 inside 100 ms.
        for (int i = 0; i < 10; i++) {
            recorder.recordAllowed(Algorithm.FIXED_WINDOW, "c1", 9_950 + i);
            recorder.recordAllowed(Algorithm.FIXED_WINDOW, "c1", 10_001 + i);
        }
        // Another client spreads 20 over 2 seconds: never more than 10 per rolling second.
        for (int i = 0; i < 20; i++) {
            recorder.recordAllowed(Algorithm.SLIDING_WINDOW_LOG, "c2", i * 100L);
        }
        assertThat(recorder.peakInRollingWindow(Algorithm.FIXED_WINDOW, 1000)).isEqualTo(20);
        assertThat(recorder.peakInRollingWindow(Algorithm.SLIDING_WINDOW_LOG, 1000)).isEqualTo(10);
        assertThat(recorder.peakInRollingWindow(Algorithm.TOKEN_BUCKET, 1000)).isZero();
    }

    @Test
    void defaultsDependOnPatternAndMode() {
        SimulationConfig live = SimulationConfig.empty().withDefaults(10);
        assertThat(live.pattern()).isEqualTo(TrafficPattern.STEADY);
        assertThat(live.mode()).isEqualTo(SimulationMode.LIVE);
        assertThat(live.durationSeconds()).isZero();
        assertThat(live.requestsPerSecond()).isEqualTo(15.0);

        SimulationConfig edge = SimulationConfig.empty()
                .withMode(SimulationMode.COMPARISON)
                .withPatternIfMissing(TrafficPattern.WINDOW_EDGE_BURST)
                .withDefaults(10);
        assertThat(edge.burstSize()).isEqualTo(10);
        assertThat(edge.durationSeconds()).isEqualTo(20);
    }

    @Test
    void rejectsOutOfRangeSettings() {
        SimulationConfig tooMany = new SimulationConfig(null, null, 10_000, null, null, null, null, null, null);
        assertThatThrownBy(() -> tooMany.withDefaults(10)).isInstanceOf(IllegalArgumentException.class);
    }
}
