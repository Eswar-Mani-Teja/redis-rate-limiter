package com.portfolio.ratelimiter.simulator;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final LoadSimulator simulator;

    public SimulatorController(LoadSimulator simulator) {
        this.simulator = simulator;
    }

    /** Start a run. Body is optional; any omitted field gets a default. */
    @PostMapping("/start")
    public SimulationStatus start(@RequestBody(required = false) SimulationConfig config) {
        return simulator.start(config);
    }

    @PostMapping("/stop")
    public SimulationStatus stop() {
        return simulator.stop();
    }

    @GetMapping("/status")
    public SimulationStatus status() {
        return simulator.status();
    }

    /**
     * Window-edge comparison: the same traffic through all five algorithms. Defaults to the
     * WINDOW_EDGE_BURST pattern for 20 seconds; any field can be overridden.
     */
    @PostMapping("/compare")
    public SimulationStatus compare(@RequestBody(required = false) SimulationConfig config) {
        SimulationConfig base = config != null ? config : SimulationConfig.empty();
        return simulator.start(base.withMode(SimulationMode.COMPARISON)
                .withPatternIfMissing(TrafficPattern.WINDOW_EDGE_BURST));
    }

    /** Report of the last finished comparison run (204 if none yet). */
    @GetMapping("/compare/report")
    public ResponseEntity<ComparisonReport> report() {
        ComparisonReport report = simulator.lastReport();
        return report == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(report);
    }
}
