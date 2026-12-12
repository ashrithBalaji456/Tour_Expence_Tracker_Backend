package com.tripexpense.tracker.service.impl;

import com.tripexpense.tracker.dto.MonthlyTrendDto;
import com.tripexpense.tracker.dto.TripAnalyticsSummaryDto;
import com.tripexpense.tracker.dto.UserAnalyticsDto;
import com.tripexpense.tracker.entity.*;
import com.tripexpense.tracker.repository.*;
import com.tripexpense.tracker.service.UserAnalyticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserAnalyticsServiceImpl implements UserAnalyticsService {

    private final UserRepository userRepository;
    private final TripGroupRepository tripGroupRepository;
    private final ExpenseRepository expenseRepository;
    private final PreTripExpenseRepository preTripExpenseRepository;
    private final PreTripMemberRepository preTripMemberRepository;
    private final MemberExpenseAllocationRepository allocationRepository;

    @Override
    @Transactional(readOnly = true)
    public UserAnalyticsDto getUserAnalytics() {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<User> userOpt = userRepository.findByUsername(currentUsername);
        if (userOpt.isEmpty()) {
            return UserAnalyticsDto.builder()
                    .username(currentUsername)
                    .totalTrips(0)
                    .activeTrips(0)
                    .completedTrips(0)
                    .tripsLastMonth(0)
                    .tripsLastYear(0)
                    .totalSpentOverall(BigDecimal.ZERO)
                    .totalSpentLast7Days(BigDecimal.ZERO)
                    .totalSpentLast30Days(BigDecimal.ZERO)
                    .totalSpentLastYear(BigDecimal.ZERO)
                    .totalPendingPayable(BigDecimal.ZERO)
                    .totalPendingReceivable(BigDecimal.ZERO)
                    .categoryBreakdown(new LinkedHashMap<>())
                    .monthlyTrend(new ArrayList<>())
                    .trips(new ArrayList<>())
                    .build();
        }

        User user = userOpt.get();
        String userEmail = user.getEmail() != null ? user.getEmail().trim() : "";
        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(currentUsername, userEmail);

        LocalDate now = LocalDate.now();
        LocalDate sevenDaysAgo = now.minusDays(7);
        LocalDate thirtyDaysAgo = now.minusDays(30);
        LocalDate oneYearAgo = now.minusDays(365);
        LocalDateTime oneMonthAgoDateTime = LocalDateTime.now().minusDays(30);
        LocalDateTime oneYearAgoDateTime = LocalDateTime.now().minusDays(365);

        int totalTrips = groups.size();
        int activeTrips = 0;
        int completedTrips = 0;
        int tripsLastMonth = 0;
        int tripsLastYear = 0;

        BigDecimal totalSpentOverall = BigDecimal.ZERO;
        BigDecimal spentLast7Days = BigDecimal.ZERO;
        BigDecimal spentLast30Days = BigDecimal.ZERO;
        BigDecimal spentLastYear = BigDecimal.ZERO;

        BigDecimal totalPendingPayable = BigDecimal.ZERO;
        BigDecimal totalPendingReceivable = BigDecimal.ZERO;

        Map<String, BigDecimal> categoryMap = new LinkedHashMap<>();
        for (Category cat : Category.values()) {
            if (cat != Category.SETTLEMENT) {
                categoryMap.put(cat.name(), BigDecimal.ZERO);
            }
        }

        Map<String, BigDecimal> monthlyMap = new TreeMap<>();
        DateTimeFormatter monthYearFormat = DateTimeFormatter.ofPattern("MMM yyyy");

        List<TripAnalyticsSummaryDto> tripSummaries = new ArrayList<>();

        for (TripGroup group : groups) {
            String status = group.getStatus() != null ? group.getStatus().toUpperCase() : "ACTIVE";
            if ("COMPLETED".equalsIgnoreCase(status)) {
                completedTrips++;
            } else {
                activeTrips++;
            }

            if (group.getCreatedAt() != null) {
                if (group.getCreatedAt().isAfter(oneMonthAgoDateTime)) {
                    tripsLastMonth++;
                }
                if (group.getCreatedAt().isAfter(oneYearAgoDateTime)) {
                    tripsLastYear++;
                }
            }

            boolean isCreator = group.getCreator().getUsername().equalsIgnoreCase(currentUsername);

            // Fetch expenses & members
            List<Expense> expenses = expenseRepository.findByTripGroup(group);
            List<PreTripExpense> preTripExpenses = preTripExpenseRepository.findByTripGroup(group);
            List<PreTripMember> members = preTripMemberRepository.findByTripGroup(group);
            List<MemberExpenseAllocation> allocations = allocationRepository.findByMemberIn(members);

            int memberCount = !members.isEmpty()
                    ? members.size()
                    : ((group.getMemberUsernames() != null ? group.getMemberUsernames().size() : 0) + 1);

            BigDecimal tripTotal = BigDecimal.ZERO;
            BigDecimal myPaid = BigDecimal.ZERO;

            for (Expense exp : expenses) {
                if (exp.getCategory() == Category.SETTLEMENT) {
                    continue;
                }
                BigDecimal amt = exp.getAmount() != null ? exp.getAmount() : BigDecimal.ZERO;
                tripTotal = tripTotal.add(amt);

                boolean isPaidByMe = matchesCurrentUser(exp.getPaidBy(), currentUsername, userEmail);
                if (isPaidByMe) {
                    myPaid = myPaid.add(amt);
                    totalSpentOverall = totalSpentOverall.add(amt);

                    LocalDate expDate = exp.getExpenseDate();
                    if (expDate != null) {
                        if (!expDate.isBefore(sevenDaysAgo)) {
                            spentLast7Days = spentLast7Days.add(amt);
                        }
                        if (!expDate.isBefore(thirtyDaysAgo)) {
                            spentLast30Days = spentLast30Days.add(amt);
                        }
                        if (!expDate.isBefore(oneYearAgo)) {
                            spentLastYear = spentLastYear.add(amt);
                        }

                        String monthKey = expDate.format(monthYearFormat);
                        monthlyMap.put(monthKey, monthlyMap.getOrDefault(monthKey, BigDecimal.ZERO).add(amt));
                    }

                    if (exp.getCategory() != null) {
                        String catName = exp.getCategory().name();
                        categoryMap.put(catName, categoryMap.getOrDefault(catName, BigDecimal.ZERO).add(amt));
                    }
                }
            }

            for (PreTripExpense ptExp : preTripExpenses) {
                BigDecimal amt = ptExp.getAmount() != null ? ptExp.getAmount() : BigDecimal.ZERO;
                tripTotal = tripTotal.add(amt);

                boolean isPaidByMe = matchesCurrentUser(ptExp.getSpentBy(), currentUsername, userEmail);
                if (isPaidByMe) {
                    myPaid = myPaid.add(amt);
                    totalSpentOverall = totalSpentOverall.add(amt);

                    LocalDate expDate = ptExp.getExpenseDate();
                    if (expDate != null) {
                        if (!expDate.isBefore(sevenDaysAgo)) {
                            spentLast7Days = spentLast7Days.add(amt);
                        }
                        if (!expDate.isBefore(thirtyDaysAgo)) {
                            spentLast30Days = spentLast30Days.add(amt);
                        }
                        if (!expDate.isBefore(oneYearAgo)) {
                            spentLastYear = spentLastYear.add(amt);
                        }

                        String monthKey = expDate.format(monthYearFormat);
                        monthlyMap.put(monthKey, monthlyMap.getOrDefault(monthKey, BigDecimal.ZERO).add(amt));
                    }

                    String catName = "TRANSPORT";
                    if (ptExp.getTitle() != null && ptExp.getTitle().toLowerCase().contains("hotel")) {
                        catName = "ACCOMMODATION";
                    }
                    categoryMap.put(catName, categoryMap.getOrDefault(catName, BigDecimal.ZERO).add(amt));
                }
            }

            // Calculate user's share in this trip
            BigDecimal myShare = BigDecimal.ZERO;
            Optional<PreTripMember> myMemberRecord = members.stream()
                    .filter(m -> matchesCurrentUser(m.getName(), currentUsername, userEmail))
                    .findFirst();

            if (myMemberRecord.isPresent() && !allocations.isEmpty()) {
                Long myMemberId = myMemberRecord.get().getId();
                myShare = allocations.stream()
                        .filter(a -> a.getMember().getId().equals(myMemberId))
                        .map(MemberExpenseAllocation::getAllocatedAmount)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            } else if (memberCount > 0) {
                myShare = tripTotal.divide(BigDecimal.valueOf(memberCount), 2, RoundingMode.HALF_UP);
            }

            BigDecimal netBalance = myPaid.subtract(myShare);
            BigDecimal pendingPayment = BigDecimal.ZERO;

            if (netBalance.compareTo(BigDecimal.ZERO) < 0) {
                pendingPayment = netBalance.abs();
                totalPendingPayable = totalPendingPayable.add(pendingPayment);
            } else if (netBalance.compareTo(BigDecimal.ZERO) > 0) {
                totalPendingReceivable = totalPendingReceivable.add(netBalance);
            }

            tripSummaries.add(TripAnalyticsSummaryDto.builder()
                    .groupId(group.getId())
                    .groupName(group.getName())
                    .status(status)
                    .isCreator(isCreator)
                    .createdAt(group.getCreatedAt())
                    .memberCount(memberCount)
                    .totalTripExpense(tripTotal)
                    .myPaid(myPaid)
                    .myShare(myShare)
                    .netBalance(netBalance)
                    .pendingPayment(pendingPayment)
                    .build());
        }

        // Sort trips latest first
        tripSummaries.sort((a, b) -> {
            if (a.getCreatedAt() == null || b.getCreatedAt() == null) return 0;
            return b.getCreatedAt().compareTo(a.getCreatedAt());
        });

        // Convert monthly trend to ordered list
        List<MonthlyTrendDto> monthlyTrend = monthlyMap.entrySet().stream()
                .map(e -> MonthlyTrendDto.builder()
                        .month(e.getKey())
                        .amount(e.getValue())
                        .build())
                .toList();

        return UserAnalyticsDto.builder()
                .username(currentUsername)
                .needsUsernameSetup(Boolean.FALSE.equals(user.getUsernameConfigured()))
                .totalTrips(totalTrips)
                .activeTrips(activeTrips)
                .completedTrips(completedTrips)
                .tripsLastMonth(tripsLastMonth)
                .tripsLastYear(tripsLastYear)
                .totalSpentOverall(totalSpentOverall)
                .totalSpentLast7Days(spentLast7Days)
                .totalSpentLast30Days(spentLast30Days)
                .totalSpentLastYear(spentLastYear)
                .totalPendingPayable(totalPendingPayable)
                .totalPendingReceivable(totalPendingReceivable)
                .categoryBreakdown(categoryMap)
                .monthlyTrend(monthlyTrend)
                .trips(tripSummaries)
                .build();
    }

    private boolean matchesCurrentUser(String candidate, String username, String email) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        String trimmed = candidate.trim();
        return trimmed.equalsIgnoreCase(username) || (!email.isBlank() && trimmed.equalsIgnoreCase(email));
    }
}
