package com.rescuegrid.web;

import com.rescuegrid.service.InternalsMetricsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/internals")
public class InternalsController {

    private final InternalsMetricsService metricsService;

    public InternalsController(InternalsMetricsService metricsService) {
        this.metricsService = metricsService;
    }

    @GetMapping("/metrics")
    public Map<String, Object> getMetrics() {
        return metricsService.snapshot();
    }
}
