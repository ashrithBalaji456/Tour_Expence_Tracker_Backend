package com.tripexpense.tracker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripexpense.tracker.dto.AuthResponse;
import com.tripexpense.tracker.dto.GoogleOAuthRequest;
import com.tripexpense.tracker.entity.TripGroup;
import com.tripexpense.tracker.entity.User;
import com.tripexpense.tracker.repository.TripGroupRepository;
import com.tripexpense.tracker.repository.UserRepository;
import com.tripexpense.tracker.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class GoogleOAuthService {

    private final UserRepository userRepository;
    private final TripGroupRepository tripGroupRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${google.client.id:}")
    private String expectedClientId;

    @Transactional
    public AuthResponse authenticateWithGoogle(GoogleOAuthRequest request) {
        if ((request.getIdToken() == null || request.getIdToken().isBlank()) &&
            (request.getAccessToken() == null || request.getAccessToken().isBlank())) {
            throw new IllegalArgumentException("Google ID Token or Access Token is required!");
        }

        JsonNode googleProfile = verifyAndFetchProfile(request);
        if (googleProfile == null || !googleProfile.has("email")) {
            throw new RuntimeException("Failed to verify Google token or extract email from Google profile.");
        }

        String email = googleProfile.get("email").asText().toLowerCase().trim();
        String sub = googleProfile.has("sub") ? googleProfile.get("sub").asText() : null;
        String name = googleProfile.has("name") ? googleProfile.get("name").asText() : "";
        String picture = googleProfile.has("picture") ? googleProfile.get("picture").asText() : null;

        log.info("Processing Google OAuth authentication for email: {}", email);

        // 1. Look for existing user by Email (Bidirectional Account Linking, case-insensitive)
        Optional<User> existingUserOpt = userRepository.findFirstByEmailIgnoreCase(email);

        User user;
        if (existingUserOpt.isPresent()) {
            user = existingUserOpt.get();
            log.info("Linked existing user account '{}' to Google OAuth for email '{}'", user.getUsername(), email);
            if (user.getProvider() == null || "LOCAL".equalsIgnoreCase(user.getProvider())) {
                user.setProvider("GOOGLE");
            }
            if (sub != null && user.getProviderId() == null) {
                user.setProviderId(sub);
            }
            if (picture != null && user.getPicture() == null) {
                user.setPicture(picture);
            }
            user = userRepository.save(user);
        } else {
            // Assign an internal temporary handle until the user selects their public username
            String tempUsername;
            do {
                tempUsername = "user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            } while (userRepository.existsByUsernameIgnoreCase(tempUsername));

            user = User.builder()
                    .username(tempUsername)
                    .email(email)
                    .password(passwordEncoder.encode(UUID.randomUUID().toString()))
                    .provider("GOOGLE")
                    .providerId(sub)
                    .picture(picture)
                    .usernameConfigured(false)
                    .build();

            user = userRepository.save(user);
            log.info("Created new Google user account '{}' awaiting username setup for email '{}'", user.getUsername(), email);
        }

        boolean needsUsernameSetup = Boolean.FALSE.equals(user.getUsernameConfigured());
        String suggestedUsername = null;
        if (needsUsernameSetup) {
            String base = generateBaseUsername(email, name);
            String candidate = base;
            int counter = 1;
            while (userRepository.existsByUsernameIgnoreCase(candidate)) {
                candidate = base + (counter++);
            }
            suggestedUsername = candidate;
        }

        String jwtToken = jwtTokenProvider.generateToken(user.getUsername());
        List<TripGroup> groups = tripGroupRepository.findAssociatedGroups(user.getUsername(), user.getEmail());

        AuthResponse.AuthResponseBuilder builder = AuthResponse.builder()
                .token(jwtToken)
                .username(user.getUsername())
                .email(user.getEmail())
                .picture(user.getPicture())
                .needsUsernameSetup(needsUsernameSetup)
                .suggestedUsername(suggestedUsername);

        if (!groups.isEmpty()) {
            TripGroup activeGroup = groups.get(0);
            builder.hasGroup(true)
                    .groupId(activeGroup.getId())
                    .groupName(activeGroup.getName())
                    .isCreator(activeGroup.getCreator().getUsername().equalsIgnoreCase(user.getUsername()))
                    .createdAt(activeGroup.getCreatedAt())
                    .memberCount(activeGroup.getMemberUsernames() != null ? activeGroup.getMemberUsernames().size() : 0);
        } else {
            builder.hasGroup(false);
        }

        return builder.build();
    }

    private JsonNode verifyAndFetchProfile(GoogleOAuthRequest request) {
        try {
            // First try Google ID Token verification via Google's tokeninfo endpoint
            if (request.getIdToken() != null && !request.getIdToken().isBlank()) {
                String tokenInfoUrl = "https://oauth2.googleapis.com/tokeninfo?id_token=" + request.getIdToken().trim();
                ResponseEntity<String> response = restTemplate.getForEntity(tokenInfoUrl, String.class);
                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    JsonNode json = objectMapper.readTree(response.getBody());
                    if (expectedClientId != null && !expectedClientId.isBlank()) {
                        String aud = json.has("aud") ? json.get("aud").asText() : "";
                        if (!aud.equals(expectedClientId) && !expectedClientId.contains(aud)) {
                            log.warn("Token aud '{}' does not strictly match configured google.client.id '{}'", aud, expectedClientId);
                        }
                    }
                    return json;
                }
            }

            // Fallback: Try Access Token userinfo endpoint
            if (request.getAccessToken() != null && !request.getAccessToken().isBlank()) {
                HttpHeaders headers = new HttpHeaders();
                headers.setBearerAuth(request.getAccessToken().trim());
                HttpEntity<?> entity = new HttpEntity<>(headers);
                ResponseEntity<String> response = restTemplate.exchange(
                        "https://www.googleapis.com/oauth2/v3/userinfo",
                        HttpMethod.GET,
                        entity,
                        String.class
                );
                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    return objectMapper.readTree(response.getBody());
                }
            }
        } catch (Exception e) {
            log.error("Error validating Google token with Google OAuth endpoints: {}", e.getMessage());
            throw new RuntimeException("Google token validation failed: " + e.getMessage());
        }
        return null;
    }

    private String generateBaseUsername(String email, String name) {
        if (name != null && !name.isBlank()) {
            String sanitized = name.trim().toLowerCase().replaceAll("[^a-z0-9_]", "_");
            if (sanitized.length() >= 3) {
                return sanitized.length() > 20 ? sanitized.substring(0, 20) : sanitized;
            }
        }
        String prefix = email.split("@")[0].toLowerCase().replaceAll("[^a-z0-9_]", "_");
        return prefix.length() > 20 ? prefix.substring(0, 20) : prefix;
    }
}
