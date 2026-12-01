package com.example.story.auth.service;

import com.example.story.auth.entity.AuthSession;
import com.example.story.auth.entity.AuthUser;
import com.example.story.auth.repository.AuthSessionRepository;
import com.example.story.auth.repository.AuthUserRepository;
import com.example.story.auth.security.JwtService;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefreshSessionService {

    private static final String ROTATED = "ROTATED";
    private static final String TOKEN_REUSE = "TOKEN_REUSE";
    private static final String LOGOUT = "LOGOUT";

    private final AuthSessionRepository sessions;
    private final AuthUserRepository users;
    private final JwtService jwtService;

    @Transactional
    public AuthTokens issue(AuthUser user, String userAgent, String ipAddress) {
        return createSession(user, UUID.randomUUID(), userAgent, ipAddress).tokens();
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthTokens rotate(String refreshToken, String userAgent, String ipAddress) {
        JwtService.RefreshTokenClaims claims = parseRequired(refreshToken);
        AuthSession current = sessions.findByIdForUpdate(claims.sessionId())
                .orElseThrow(() -> new InvalidRefreshTokenException("Refresh session not found"));
        Instant now = Instant.now();

        if (!hashMatches(current.getRefreshTokenHash(), refreshToken)) {
            sessions.revokeActiveFamily(current.getFamilyId(), now, TOKEN_REUSE);
            throw new InvalidRefreshTokenException("Refresh token does not match its session");
        }
        if (current.getRevokedAt() != null) {
            sessions.revokeActiveFamily(current.getFamilyId(), now, TOKEN_REUSE);
            throw new InvalidRefreshTokenException("Refresh token has already been used");
        }
        if (!current.getExpiresAt().isAfter(now)) {
            current.setRevokedAt(now);
            current.setRevocationReason("EXPIRED");
            throw new InvalidRefreshTokenException("Refresh token expired");
        }

        AuthUser user = users.findById(current.getUserId())
                .orElseThrow(() -> new InvalidRefreshTokenException("User not found"));
        if (!user.getEmail().equals(claims.subject())) {
            sessions.revokeActiveFamily(current.getFamilyId(), now, TOKEN_REUSE);
            throw new InvalidRefreshTokenException("Refresh token subject mismatch");
        }
        if (Boolean.TRUE.equals(user.getBanned())) {
            sessions.revokeAllActiveForUser(user.getId(), now, "USER_BANNED");
            throw new InvalidRefreshTokenException("User is banned");
        }

        current.setLastUsedAt(now);
        current.setRevokedAt(now);
        current.setRevocationReason(ROTATED);

        IssuedSession replacement = createSession(user, current.getFamilyId(), userAgent, ipAddress);
        current.setReplacedBySessionId(replacement.sessionId());
        sessions.save(current);
        return replacement.tokens();
    }

    @Transactional
    public void revoke(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        try {
            JwtService.RefreshTokenClaims claims = jwtService.extractRefreshTokenClaims(refreshToken);
            sessions.findByIdForUpdate(claims.sessionId()).ifPresent(session -> {
                if (hashMatches(session.getRefreshTokenHash(), refreshToken)) {
                    sessions.revokeActiveFamily(session.getFamilyId(), Instant.now(), LOGOUT);
                }
            });
        } catch (JwtException | IllegalArgumentException ignored) {
            // Logout is idempotent. Invalid or expired cookies are simply cleared by the controller.
        }
    }

    @Transactional
    public int revokeAllForUser(Long userId, String reason) {
        return sessions.revokeAllActiveForUser(userId, Instant.now(), reason);
    }

    private IssuedSession createSession(AuthUser user, UUID familyId, String userAgent, String ipAddress) {
        UUID sessionId = UUID.randomUUID();
        String refreshToken = jwtService.generateRefreshToken(user, sessionId);
        JwtService.RefreshTokenClaims claims = jwtService.extractRefreshTokenClaims(refreshToken);
        Instant now = Instant.now();

        AuthSession session = new AuthSession();
        session.setId(sessionId);
        session.setFamilyId(familyId);
        session.setUserId(user.getId());
        session.setRefreshTokenHash(hash(refreshToken));
        session.setCreatedAt(now);
        session.setExpiresAt(claims.expiresAt());
        session.setUserAgent(limit(userAgent, 512));
        session.setIpAddress(limit(ipAddress, 64));
        sessions.save(session);

        return new IssuedSession(
                sessionId,
                new AuthTokens(jwtService.generateAccessToken(user, sessionId), refreshToken)
        );
    }

    private JwtService.RefreshTokenClaims parseRequired(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new InvalidRefreshTokenException("Refresh token is missing");
        }
        try {
            return jwtService.extractRefreshTokenClaims(refreshToken);
        } catch (JwtException | IllegalArgumentException exception) {
            throw new InvalidRefreshTokenException("Invalid refresh token");
        }
    }

    private static boolean hashMatches(String expectedHash, String token) {
        byte[] expected = expectedHash.getBytes(StandardCharsets.US_ASCII);
        byte[] actual = hash(token).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String limit(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private record IssuedSession(UUID sessionId, AuthTokens tokens) {
    }
}
