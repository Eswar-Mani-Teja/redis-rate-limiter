package com.portfolio.ratelimiter.codetour;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CodeTourController {

    private final CodeTour tour;

    public CodeTourController(CodeTour tour) {
        this.tour = tour;
    }

    @GetMapping("/api/code-tour")
    public List<CodeTour.Stop> codeTour() {
        return tour.stops();
    }
}
