package com.tripexpense.tracker.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserAnalyticsDto {
    private String username;
    private boolean needsUsernameSetup;
    private int totalTrips;
    private int activeTrips;
    private int completedTrips;
    private int tripsLastMonth;
    private int tripsLastYear;

    private BigDecimal totalSpentOverall;
    private BigDecimal totalSpentLast7Days;
    private BigDecimal totalSpentLast30Days;
    private BigDecimal totalSpentLastYear;

    private BigDecimal totalPendingPayable;    // Total money user owes to others
    private BigDecimal totalPendingReceivable; // Total money others owe to user

    private Map<String, BigDecimal> categoryBreakdown;
    private List<MonthlyTrendDto> monthlyTrend;
    private List<TripAnalyticsSummaryDto> trips;
}
