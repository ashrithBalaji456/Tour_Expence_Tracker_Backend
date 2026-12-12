package com.tripexpense.tracker.controller;

import com.tripexpense.tracker.dto.*;
import com.tripexpense.tracker.entity.PreTripMember;
import com.tripexpense.tracker.entity.TripGroup;
import com.tripexpense.tracker.entity.User;
import com.tripexpense.tracker.repository.PreTripMemberRepository;
import com.tripexpense.tracker.repository.TripGroupRepository;
import com.tripexpense.tracker.repository.UserRepository;
import com.tripexpense.tracker.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserRepository userRepository;
    private final TripGroupRepository tripGroupRepository;
    private final PreTripMemberRepository preTripMemberRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final JdbcTemplate jdbcTemplate;
    private final com.tripexpense.tracker.service.GoogleOAuthService googleOAuthService;

    @PostMapping("/google")
    public ResponseEntity<AuthResponse> googleLogin(@RequestBody GoogleOAuthRequest request) {
        return ResponseEntity.ok(googleOAuthService.authenticateWithGoogle(request));
    }

    @PostMapping("/register")
    public ResponseEntity<String> register(@RequestBody RegisterRequest request) {
        String cleanUsername = request.getUsername() != null ? request.getUsername().trim() : "";
        String cleanEmail = request.getEmail() != null ? request.getEmail().trim().toLowerCase() : "";
        if (cleanUsername.isBlank()) {
            return ResponseEntity.badRequest().body("Username is required!");
        }
        if (cleanUsername.contains("@")) {
            return ResponseEntity.badRequest().body("Username cannot be an email address.");
        }
        if (userRepository.existsByUsernameIgnoreCase(cleanUsername)) {
            return ResponseEntity.badRequest().body("Username already exists!");
        }

        User user = User.builder()
                .username(cleanUsername)
                .password(passwordEncoder.encode(request.getPassword()))
                .email(cleanEmail)
                .usernameConfigured(true)
                .build();

        userRepository.save(user);
        return ResponseEntity.ok("User registered successfully!");
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody AuthRequest request) {
        Optional<User> userOpt = userRepository.findByUsername(request.getUsername().trim());
        if (userOpt.isEmpty() || !passwordEncoder.matches(request.getPassword(), userOpt.get().getPassword())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid username or password!");
        }

        User user = userOpt.get();
        String token = jwtTokenProvider.generateToken(user.getUsername());

        // Find active group for user
        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(user.getUsername(), user.getEmail());
        
        AuthResponse.AuthResponseBuilder builder = AuthResponse.builder()
                .token(token)
                .username(user.getUsername())
                .email(user.getEmail())
                .picture(user.getPicture())
                .needsUsernameSetup(Boolean.FALSE.equals(user.getUsernameConfigured()));

        if (!groups.isEmpty()) {
            TripGroup activeGroup = groups.get(0); // Take the first active group
            builder.hasGroup(true)
                    .groupId(activeGroup.getId())
                    .groupName(activeGroup.getName())
                    .isCreator(activeGroup.getCreator().getUsername().equalsIgnoreCase(user.getUsername()));
        } else {
            builder.hasGroup(false);
        }

        return ResponseEntity.ok(builder.build());
    }

    @GetMapping("/username-available")
    public ResponseEntity<Map<String, Object>> usernameAvailable(@RequestParam String username) {
        String clean = username != null ? username.trim() : "";
        String validationError = validateUsernameFormat(clean);
        if (validationError != null) {
            return ResponseEntity.ok(Map.of("available", false, "message", validationError));
        }

        String currentAuthName = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getName()
                : "";
        Optional<User> existing = userRepository.findByUsernameIgnoreCase(clean);
        boolean available = existing.isEmpty()
                || (!currentAuthName.isBlank() && existing.get().getUsername().equalsIgnoreCase(currentAuthName));

        return ResponseEntity.ok(Map.of(
                "available", available,
                "message", available ? "Username is available!" : "This username is already taken."
        ));
    }

    @PutMapping("/username")
    @Transactional
    public ResponseEntity<?> updateUsername(@RequestBody Map<String, String> body) {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getName()
                : "";
        Optional<User> userOpt = userRepository.findByUsername(currentUsername);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized");
        }

        User user = userOpt.get();
        String desiredUsername = body.getOrDefault("username", "").trim();
        String validationError = validateUsernameFormat(desiredUsername);
        if (validationError != null) {
            return ResponseEntity.badRequest().body(validationError);
        }

        Optional<User> duplicate = userRepository.findByUsernameIgnoreCase(desiredUsername);
        if (duplicate.isPresent() && !duplicate.get().getId().equals(user.getId())) {
            return ResponseEntity.badRequest().body("Username \"" + desiredUsername + "\" is already taken. Please choose another.");
        }

        String oldUsername = user.getUsername();
        String email = user.getEmail() != null ? user.getEmail().trim() : "";

        user.setUsername(desiredUsername);
        user.setUsernameConfigured(true);
        userRepository.save(user);

        // Migrate any existing group/member/expense references from old temp username or email to the chosen username
        jdbcTemplate.update(
                "UPDATE trip_group_members SET username = ? WHERE LOWER(username) = LOWER(?) OR (? <> '' AND LOWER(username) = LOWER(?))",
                desiredUsername, oldUsername, email, email
        );
        jdbcTemplate.update(
                "UPDATE pre_trip_members SET name = ? WHERE LOWER(name) = LOWER(?) OR (? <> '' AND LOWER(name) = LOWER(?))",
                desiredUsername, oldUsername, email, email
        );
        jdbcTemplate.update(
                "UPDATE expenses SET paid_by = ? WHERE LOWER(paid_by) = LOWER(?) OR (? <> '' AND LOWER(paid_by) = LOWER(?))",
                desiredUsername, oldUsername, email, email
        );
        jdbcTemplate.update(
                "UPDATE pre_trip_expenses SET spent_by = ? WHERE LOWER(spent_by) = LOWER(?) OR (? <> '' AND LOWER(spent_by) = LOWER(?))",
                desiredUsername, oldUsername, email, email
        );

        String freshToken = jwtTokenProvider.generateToken(desiredUsername);
        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(desiredUsername, email);

        AuthResponse.AuthResponseBuilder builder = AuthResponse.builder()
                .token(freshToken)
                .username(desiredUsername)
                .email(user.getEmail())
                .picture(user.getPicture())
                .needsUsernameSetup(false);

        if (!groups.isEmpty()) {
            TripGroup activeGroup = groups.get(0);
            builder.hasGroup(true)
                    .groupId(activeGroup.getId())
                    .groupName(activeGroup.getName())
                    .isCreator(activeGroup.getCreator().getUsername().equalsIgnoreCase(desiredUsername));
        } else {
            builder.hasGroup(false);
        }

        return ResponseEntity.ok(builder.build());
    }

    private String validateUsernameFormat(String username) {
        if (username.isBlank()) {
            return "Please enter a username.";
        }
        if (username.contains("@")) {
            return "Username cannot be an email address. Pick a short handle instead.";
        }
        if (username.length() < 3 || username.length() > 30) {
            return "Username must be between 3 and 30 characters.";
        }
        if (!username.matches("^[a-zA-Z0-9_.-]+$")) {
            return "Use only letters, numbers, underscores (_), dots (.), or hyphens (-).";
        }
        return null;
    }

    @GetMapping("/member-exists")
    public ResponseEntity<Map<String, Boolean>> memberExists(@RequestParam String identifier) {
        String normalizedIdentifier = identifier.trim();
        boolean exists = !normalizedIdentifier.isEmpty()
                && userRepository.findFirstByUsernameIgnoreCaseOrEmailIgnoreCase(
                        normalizedIdentifier, normalizedIdentifier)
                .isPresent();
        return ResponseEntity.ok(Map.of("exists", exists));
    }

    @PostMapping("/group")
    @Transactional
    public ResponseEntity<?> createGroup(@RequestBody GroupRequest request) {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<User> creatorOpt = userRepository.findByUsername(currentUsername);
        
        if (creatorOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized");
        }

        User creator = creatorOpt.get();
        
        // Build unique member list (ensure creator is not added manually but registered, and remove duplicates)
        List<String> members = new ArrayList<>();
        if (request.getMemberUsernames() != null) {
            for (String rawName : request.getMemberUsernames()) {
                String name = rawName.trim();
                if (name.isBlank() || name.equalsIgnoreCase(creator.getUsername())) {
                    continue;
                }
                
                Optional<User> invitedUserOpt = userRepository.findFirstByUsernameIgnoreCaseOrEmailIgnoreCase(name, name);
                if (invitedUserOpt.isPresent()) {
                    String resolvedUsername = invitedUserOpt.get().getUsername();
                    if (!resolvedUsername.equalsIgnoreCase(creator.getUsername())
                            && members.stream().noneMatch(member -> member.equalsIgnoreCase(resolvedUsername))) {
                        members.add(resolvedUsername);
                    }
                } else {
                    return ResponseEntity.badRequest()
                            .body("No account found for \"" + name + "\". Ask them to create an account first.");
                }
            }
        }

        TripGroup group = TripGroup.builder()
                .name(request.getGroupName().trim())
                .creator(creator)
                .memberUsernames(members)
                .createdAt(LocalDateTime.now(ZoneId.of("Asia/Kolkata")))
                .build();

        TripGroup savedGroup = tripGroupRepository.save(group);

        // Auto-create PreTripMember for the creator
        PreTripMember creatorMember = PreTripMember.builder()
                .name(creator.getUsername())
                .budgetLimit(new BigDecimal("10000.00"))
                .tripGroup(savedGroup)
                .build();
        preTripMemberRepository.save(creatorMember);

        // Auto-create PreTripMembers for the other invited members
        for (String mName : members) {
            PreTripMember member = PreTripMember.builder()
                    .name(mName)
                    .budgetLimit(new BigDecimal("10000.00"))
                    .tripGroup(savedGroup)
                    .build();
            preTripMemberRepository.save(member);
        }

        return ResponseEntity.ok(AuthResponse.builder()
                .hasGroup(true)
                .groupId(savedGroup.getId())
                .groupName(savedGroup.getName())
                .isCreator(true)
                .username(creator.getUsername())
                .build());
    }

    @GetMapping("/groups")
    public ResponseEntity<?> getMyGroups() {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<User> userOpt = userRepository.findByUsername(currentUsername);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized");
        }
        User user = userOpt.get();
        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(currentUsername, user.getEmail());

        List<AuthResponse> dtos = groups.stream().map(g -> {
            boolean isCreator = g.getCreator().getUsername().equalsIgnoreCase(currentUsername);
            int preTripCount = preTripMemberRepository.findByTripGroup(g).size();
            int count = preTripCount > 0
                    ? preTripCount
                    : ((g.getMemberUsernames() != null ? g.getMemberUsernames().size() : 0) + 1);
            String status = g.getStatus() != null ? g.getStatus().toUpperCase() : "ACTIVE";
            return AuthResponse.builder()
                    .groupId(g.getId())
                    .groupName(g.getName())
                    .username(currentUsername)
                    .hasGroup(true)
                    .isCreator(isCreator)
                    .createdAt(g.getCreatedAt())
                    .memberCount(count)
                    .status(status)
                    .build();
        }).toList();

        return ResponseEntity.ok(dtos);
    }

    @PutMapping("/group/{id}/status")
    public ResponseEntity<?> updateGroupStatus(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<TripGroup> groupOpt = tripGroupRepository.findById(id);
        if (groupOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TripGroup group = groupOpt.get();
        if (!group.getCreator().getUsername().equalsIgnoreCase(currentUsername)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only the trip creator (admin) can change trip status.");
        }
        String newStatus = body.getOrDefault("status", "ACTIVE").toUpperCase();
        if (!"ACTIVE".equals(newStatus) && !"COMPLETED".equals(newStatus)) {
            newStatus = "ACTIVE";
        }
        group.setStatus(newStatus);
        tripGroupRepository.save(group);
        return ResponseEntity.ok(Map.of("groupId", id, "status", newStatus));
    }

    @DeleteMapping("/group/{id}")
    @Transactional
    public ResponseEntity<?> deleteGroup(@PathVariable Long id) {
        String currentUsername = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<TripGroup> groupOpt = tripGroupRepository.findById(id);
        if (groupOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TripGroup group = groupOpt.get();
        if (!group.getCreator().getUsername().equalsIgnoreCase(currentUsername)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only the group creator (admin) can delete this trip.");
        }

        // Delete all dependent records via JdbcTemplate for efficiency and reliability
        jdbcTemplate.update("DELETE FROM expenses WHERE trip_group_id = ?", id);
        jdbcTemplate.update("DELETE FROM fund_contributions WHERE trip_group_id = ?", id);
        jdbcTemplate.update("DELETE FROM pre_trip_expenses WHERE trip_group_id = ?", id);
        jdbcTemplate.update("DELETE FROM pre_trip_members WHERE trip_group_id = ?", id);
        jdbcTemplate.update("DELETE FROM trip_group_members WHERE group_id = ?", id);

        // Finally delete the trip group
        tripGroupRepository.delete(group);

        return ResponseEntity.ok().build();
    }
}
