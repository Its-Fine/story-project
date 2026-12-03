package com.example.story.auth.controller;

import com.example.story.auth.config.StoryAuthProperties;
import com.example.story.auth.dto.AuthResponseDto;
import com.example.story.auth.dto.LoginRequestDto;
import com.example.story.auth.dto.SignupRequestDto;
import com.example.story.auth.entity.AuthUser;
import com.example.story.auth.repository.AuthUserRepository;
import com.example.story.auth.service.AuthService;
import com.example.story.auth.service.AuthTokens;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String REFRESH_COOKIE = "refreshToken";
    private static final String COOKIE_PATH = "/api/v1/auth";
    private static final String LEGACY_COOKIE_PATH = "/api/v1/auth/refresh";

    private final AuthService authService;
    private final AuthUserRepository authUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final StoryAuthProperties storyAuthProperties;

    private ResponseCookie buildRefreshCookie(String value) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(Boolean.TRUE.equals(storyAuthProperties.getCookie().getSecure()))
                .path(COOKIE_PATH)
                .maxAge(storyAuthProperties.getJwt().getExpirationRefresh())
                .sameSite(storyAuthProperties.getCookie().getSameSite())
                .build();
    }

    private ResponseCookie buildClearCookie(String path) {
        return ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true)
                .secure(Boolean.TRUE.equals(storyAuthProperties.getCookie().getSecure()))
                .path(path)
                .maxAge(Duration.ZERO)
                .sameSite(storyAuthProperties.getCookie().getSameSite())
                .build();
    }

    private String[] issueCookieHeaders(String refreshToken) {
        return new String[]{
                buildClearCookie(LEGACY_COOKIE_PATH).toString(),
                buildRefreshCookie(refreshToken).toString()
        };
    }

    private String[] clearCookieHeaders() {
        return new String[]{
                buildClearCookie(COOKIE_PATH).toString(),
                buildClearCookie(LEGACY_COOKIE_PATH).toString()
        };
    }

    @PostMapping("/signup")
    public ResponseEntity<?> postSignup(@RequestBody @Validated SignupRequestDto request,
                                        HttpServletRequest servletRequest) {
        try {
            AuthTokens tokens = authService.signup(
                    request,
                    servletRequest.getHeader(HttpHeaders.USER_AGENT),
                    servletRequest.getRemoteAddr()
            );
            AuthResponseDto result = accessTokenResponse(tokens.accessToken());
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header(HttpHeaders.SET_COOKIE, issueCookieHeaders(tokens.refreshToken()))
                    .body(result);
        } catch (Exception e) {
            HttpStatus status = "User already exists".equals(e.getMessage())
                    ? HttpStatus.CONFLICT
                    : HttpStatus.BAD_REQUEST;
            return ResponseEntity.status(status).body(new ErrorDto(e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> postLogin(@RequestBody @Validated LoginRequestDto request,
                                       HttpServletRequest servletRequest) {
        try {
            AuthTokens tokens = authService.login(
                    request,
                    servletRequest.getHeader(HttpHeaders.USER_AGENT),
                    servletRequest.getRemoteAddr()
            );
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header(HttpHeaders.SET_COOKIE, issueCookieHeaders(tokens.refreshToken()))
                    .body(accessTokenResponse(tokens.accessToken()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorDto(e.getMessage()));
        }
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> postRefresh(
            @CookieValue(value = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest servletRequest
    ) {
        try {
            AuthTokens tokens = authService.refresh(
                    refreshToken,
                    servletRequest.getHeader(HttpHeaders.USER_AGENT),
                    servletRequest.getRemoteAddr()
            );
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header(HttpHeaders.SET_COOKIE, issueCookieHeaders(tokens.refreshToken()))
                    .body(accessTokenResponse(tokens.accessToken()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, clearCookieHeaders())
                    .body(new ErrorDto(e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> postLogout(
            @CookieValue(value = REFRESH_COOKIE, required = false) String refreshToken
    ) {
        authService.logout(refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearCookieHeaders())
                .body(Map.of("message", "logged out"));
    }

    @PostMapping("/logout-all")
    public ResponseEntity<?> postLogoutAll(Authentication authentication) {
        authService.revokeAllSessions(authentication.getName(), "LOGOUT_ALL");
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearCookieHeaders())
                .body(Map.of("message", "all sessions logged out"));
    }

    @PutMapping("/reset")
    public ResponseEntity<?> putReset(
            Authentication authentication,
            @RequestBody Map<String, String> body
    ) {
        try {
            AuthUser user = authUserRepository.findByEmail(authentication.getName())
                    .orElseThrow(() -> new RuntimeException("User not found"));
            if (Boolean.TRUE.equals(user.getBanned())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ErrorDto("User is banned"));
            }
            String currentPassword = body.get("current_password");
            if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
                return ResponseEntity.badRequest().body(new ErrorDto("Wrong current password"));
            }
            String newPassword = body.get("new_password");
            if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 255) {
                return ResponseEntity.badRequest()
                        .body(new ErrorDto("Password must be between 8 and 255 characters"));
            }
            if (passwordEncoder.matches(newPassword, user.getPassword())) {
                return ResponseEntity.badRequest()
                        .body(new ErrorDto("New password must differ from current password"));
            }
            user.setPassword(passwordEncoder.encode(newPassword));
            authUserRepository.saveAndFlush(user);
            authService.revokeAllSessions(user.getId(), "PASSWORD_CHANGED");
            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, clearCookieHeaders())
                    .body(Map.of("message", "password updated"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorDto(e.getMessage()));
        }
    }

    @GetMapping("/me")
    public ResponseEntity<?> getMe(Authentication authentication) {
        return authUserRepository.findByEmail(authentication.getName())
                .map(user -> ResponseEntity.ok(Map.of(
                        "email", user.getEmail(),
                        "role", user.getRole(),
                        "roles", authUserRepository.findRoleNamesByUserId(user.getId()),
                        "permissions", authUserRepository.findPermissionNamesByUserId(user.getId()))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static AuthResponseDto accessTokenResponse(String accessToken) {
        AuthResponseDto result = new AuthResponseDto();
        result.setAccessToken(accessToken);
        return result;
    }

    public static class ErrorDto {
        public String message;

        public ErrorDto(String message) {
            this.message = message;
        }
    }
}
