package com.example.story.auth.service;

import com.example.story.auth.dto.LoginRequestDto;
import com.example.story.auth.dto.SignupRequestDto;
import com.example.story.auth.entity.AuthUser;
import com.example.story.auth.repository.AuthUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Period;

@Service
@Transactional
@RequiredArgsConstructor
public class AuthService {

    private final AuthUserRepository authUserRepository;
    private final RefreshSessionService refreshSessionService;
    private final PasswordEncoder passwordEncoder;

    public AuthTokens signup(SignupRequestDto dto, String userAgent, String ipAddress) {
        if (!Boolean.TRUE.equals(dto.getConsent())) {
            throw new RuntimeException("Consent is required");
        }

        int age = Period.between(dto.getBirthDate(), LocalDate.now()).getYears();
        if (age < 18 && !Boolean.TRUE.equals(dto.getParentConsent())) {
            throw new RuntimeException("For users under 18, parental consent is required");
        }

        if (authUserRepository.findByEmail(dto.getEmail()).isPresent()) {
            throw new RuntimeException("User already exists");
        }

        AuthUser user = new AuthUser();
        user.setEmail(dto.getEmail());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setFirstName(dto.getFirstName());
        user.setLastName(dto.getLastName());
        user.setBirthDate(dto.getBirthDate());
        user.setRole("PARTICIPANT");
        user.setConsent(Boolean.TRUE.equals(dto.getConsent()));
        user.setParentConsent(Boolean.TRUE.equals(dto.getParentConsent()));

        authUserRepository.saveAndFlush(user);
        authUserRepository.assignRole(user.getId(), "PARTICIPANT");

        return refreshSessionService.issue(user, userAgent, ipAddress);
    }

    public AuthTokens login(LoginRequestDto dto, String userAgent, String ipAddress) {
        AuthUser user = authUserRepository.findByEmail(dto.getEmail())
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (!passwordEncoder.matches(dto.getPassword(), user.getPassword())) {
            throw new RuntimeException("Invalid credentials");
        }

        if (Boolean.TRUE.equals(user.getBanned())) {
            throw new RuntimeException("User is banned");
        }

        return refreshSessionService.issue(user, userAgent, ipAddress);
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthTokens refresh(String refreshToken, String userAgent, String ipAddress) {
        return refreshSessionService.rotate(refreshToken, userAgent, ipAddress);
    }

    public void logout(String refreshToken) {
        refreshSessionService.revoke(refreshToken);
    }

    public int revokeAllSessions(Long userId, String reason) {
        return refreshSessionService.revokeAllForUser(userId, reason);
    }

    public int revokeAllSessions(String email, String reason) {
        AuthUser user = authUserRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return revokeAllSessions(user.getId(), reason);
    }

}
