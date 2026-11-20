package com.tripexpense.tracker.controller;

import com.tripexpense.tracker.dto.DashboardSummaryDto;
import com.tripexpense.tracker.dto.UserAnalyticsDto;
import com.tripexpense.tracker.service.DashboardService;
import com.tripexpense.tracker.service.UserAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;
    private final UserAnalyticsService userAnalyticsService;

    @GetMapping("/summary")
    public ResponseEntity<DashboardSummaryDto> getSummary() {
        DashboardSummaryDto summary = dashboardService.getSummary();
        return ResponseEntity.ok(summary);
    }

    @GetMapping("/user-overview")
    public ResponseEntity<UserAnalyticsDto> getUserOverview() {
        UserAnalyticsDto overview = userAnalyticsService.getUserAnalytics();
        return ResponseEntity.ok(overview);
    }
}
