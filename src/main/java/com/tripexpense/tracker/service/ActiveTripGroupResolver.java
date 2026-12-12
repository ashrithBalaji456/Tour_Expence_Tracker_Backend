package com.tripexpense.tracker.service;

import com.tripexpense.tracker.entity.PreTripMember;
import com.tripexpense.tracker.entity.TripGroup;
import com.tripexpense.tracker.entity.User;
import com.tripexpense.tracker.repository.PreTripMemberRepository;
import com.tripexpense.tracker.repository.TripGroupRepository;
import com.tripexpense.tracker.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ActiveTripGroupResolver {

    private final TripGroupRepository tripGroupRepository;
    private final UserRepository userRepository;
    private final PreTripMemberRepository preTripMemberRepository;

    /**
     * Resolves the currently targeted TripGroup from the X-Trip-Group-Id header or groupId query parameter.
     * Falls back to the user's most recent associated group only when no group ID is explicitly requested.
     */
    public TripGroup resolveOrNull() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        User currentUser = userRepository.findByUsername(username).orElse(null);
        String email = currentUser != null && currentUser.getEmail() != null
                ? currentUser.getEmail().trim()
                : "";

        String requestedGroupId = extractRequestedGroupId();
        if (requestedGroupId != null) {
            Long groupId;
            try {
                groupId = Long.parseLong(requestedGroupId);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid trip group ID: " + requestedGroupId);
            }

            TripGroup group = tripGroupRepository.findById(groupId)
                    .orElseThrow(() -> new RuntimeException("Trip group not found with ID: " + groupId));

            if (!hasGroupAccess(group, username, email)) {
                throw new AccessDeniedException("You do not have access to this trip group.");
            }
            return group;
        }

        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(username, email);
        return groups.isEmpty() ? null : groups.get(0);
    }

    /**
     * Resolves the active TripGroup and throws when the user does not belong to any group yet.
     */
    public TripGroup resolveRequired() {
        TripGroup group = resolveOrNull();
        if (group == null) {
            String username = SecurityContextHolder.getContext().getAuthentication().getName();
            throw new RuntimeException("No active trip group found for user: " + username);
        }
        return group;
    }

    private String extractRequestedGroupId() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return null;
        }
        var request = attributes.getRequest();
        String candidate = normalizeGroupId(request.getHeader("X-Trip-Group-Id"));
        if (candidate == null) {
            candidate = normalizeGroupId(request.getParameter("groupId"));
        }
        return candidate;
    }

    private String normalizeGroupId(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed) || "undefined".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }

    private boolean hasGroupAccess(TripGroup group, String username, String email) {
        if (group.getCreator() != null && group.getCreator().getUsername().equalsIgnoreCase(username)) {
            return true;
        }
        if (group.getMemberUsernames() != null && group.getMemberUsernames().stream()
                .filter(m -> m != null && !m.isBlank())
                .map(String::trim)
                .anyMatch(m -> m.equalsIgnoreCase(username) || (!email.isBlank() && m.equalsIgnoreCase(email)))) {
            return true;
        }
        List<PreTripMember> preTripMembers = preTripMemberRepository.findByTripGroup(group);
        return preTripMembers.stream()
                .map(PreTripMember::getName)
                .filter(n -> n != null && !n.isBlank())
                .map(String::trim)
                .anyMatch(n -> n.equalsIgnoreCase(username) || (!email.isBlank() && n.equalsIgnoreCase(email)));
    }
}
