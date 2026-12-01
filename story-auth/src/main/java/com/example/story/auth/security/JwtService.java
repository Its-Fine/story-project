package com.example.story.auth.security;

import com.example.story.auth.config.StoryAuthProperties;
import com.example.story.auth.entity.AuthUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.security.Key;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class JwtService {

    private static final String TOKEN_TYPE_CLAIM = "token_type";
    private static final String ACCESS_TOKEN = "ACCESS";
    private static final String REFRESH_TOKEN = "REFRESH";

    private final StoryAuthProperties storyAuthProperties;

    private Key getSigningKey() {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(storyAuthProperties.getJwt().getSecret()));
    }

    public String generateAccessToken(AuthUser user, UUID sessionId) {
        return generateToken(
                user,
                ACCESS_TOKEN,
                storyAuthProperties.getJwt().getExpirationAccess().toMillis(),
                sessionId
        );
    }

    public String generateRefreshToken(AuthUser user, UUID sessionId) {
        return generateToken(
                user,
                REFRESH_TOKEN,
                storyAuthProperties.getJwt().getExpirationRefresh().toMillis(),
                sessionId
        );
    }

    private String generateToken(AuthUser user, String tokenType, long expirationMillis, UUID tokenId) {
        Date now = new Date();
        return Jwts.builder()
                .setId(tokenId.toString())
                .setSubject(user.getEmail())
                .claim("role", user.getRole())
                .claim(TOKEN_TYPE_CLAIM, tokenType)
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + expirationMillis))
                .signWith(getSigningKey(), io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    public String extractAccessTokenSubject(String token) {
        return extractAccessTokenClaims(token).subject();
    }

    public AccessTokenClaims extractAccessTokenClaims(String token) {
        Claims claims = parseClaims(token, ACCESS_TOKEN);
        return new AccessTokenClaims(
                claims.getSubject(),
                parseTokenId(claims, "Access")
        );
    }

    public String extractRefreshTokenSubject(String token) {
        return extractRefreshTokenClaims(token).subject();
    }

    public RefreshTokenClaims extractRefreshTokenClaims(String token) {
        Claims claims = parseClaims(token, REFRESH_TOKEN);
        return new RefreshTokenClaims(
                claims.getSubject(),
                parseTokenId(claims, "Refresh"),
                claims.getExpiration().toInstant()
        );
    }

    public boolean isAccessTokenValid(String token) {
        try {
            extractAccessTokenClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    public boolean isRefreshTokenValid(String token) {
        try {
            extractRefreshTokenClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    private String parseSubject(String token, String expectedType) {
        return parseClaims(token, expectedType).getSubject();
    }

    private Claims parseClaims(String token, String expectedType) {
        var parser = Jwts.parserBuilder()
                .setSigningKey(getSigningKey())
                .require(TOKEN_TYPE_CLAIM, expectedType)
                .build();
        Claims claims;
        try {
            claims = parser.parseClaimsJws(token).getBody();
        } catch (IllegalStateException e) {
            // JJWT 0.11 throws this for non-scalar date claims such as exp: {}.
            throw new MalformedJwtException("Invalid token claims", e);
        }
        String subject = claims.get(Claims.SUBJECT, String.class);
        Date expiration = claims.getExpiration();
        if (subject == null || subject.isBlank() || expiration == null || !expiration.after(new Date())) {
            throw new MalformedJwtException("Token must have a subject and a future expiration");
        }
        return claims;
    }

    private UUID parseTokenId(Claims claims, String tokenKind) {
        String tokenId = claims.getId();
        if (tokenId == null || tokenId.isBlank()) {
            throw new MalformedJwtException(tokenKind + " token must have a session id");
        }
        try {
            return UUID.fromString(tokenId);
        } catch (IllegalArgumentException exception) {
            throw new MalformedJwtException("Invalid " + tokenKind.toLowerCase() + " session id", exception);
        }
    }

    public record AccessTokenClaims(String subject, UUID sessionId) {
    }

    public record RefreshTokenClaims(String subject, UUID sessionId, Instant expiresAt) {
    }
}
