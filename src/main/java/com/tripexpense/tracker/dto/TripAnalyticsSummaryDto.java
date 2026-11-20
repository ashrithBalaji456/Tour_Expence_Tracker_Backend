package com.tripexpense.tracker.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TripAnalyticsSummaryDto {
    private Long groupId;
    private String groupName;
    private String status; // ACTIVE | COMPLETED
    
    @JsonProperty("isCreator")
    private boolean isCreator;
    
    private LocalDateTime createdAt;
    private int memberCount;

    private BigDecimal totalTripExpense;
    private BigDecimal myPaid;         // Total amount this user paid directly
    private BigDecimal myShare;        // Total allocated share for this user
    private BigDecimal netBalance;     // myPaid - myShare (positive = to receive, negative = to pay)
    private BigDecimal pendingPayment; // if netBalance < 0: abs(netBalance), else 0
}
