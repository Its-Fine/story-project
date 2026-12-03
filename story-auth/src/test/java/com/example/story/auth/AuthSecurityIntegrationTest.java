package com.example.story.auth;

import com.example.story.auth.entity.AuthUser;
import com.example.story.auth.repository.AuthSessionRepository;
import com.example.story.auth.repository.AuthUserRepository;
import com.example.story.auth.security.JwtService;
import com.example.story.testsupport.JwtTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthSecurityIntegrationTest {

    private static final String LOGIN =
            "{\"email\":\"security-test@example.com\",\"password\":\"Password123!\"}";
    private static final String RESET =
            "{\"current_password\":\"Password123!\",\"new_password\":\"NewPassword123!\"}";

    @Autowired MockMvc mvc;
    @Autowired AuthUserRepository users;
    @Autowired AuthSessionRepository sessions;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper objectMapper;

    AuthUser user;
    String access;
    String refresh;

    @BeforeEach
    void createUserAndSession() throws Exception {
        sessions.deleteAllInBatch();
        users.deleteAll();

        user = new AuthUser();
        user.setEmail(JwtTokens.EMAIL);
        user.setPassword(passwords.encode("Password123!"));
        user.setFirstName("Security");
        user.setLastName("Test");
        user.setBirthDate(LocalDate.of(2000, 1, 1));
        user = users.saveAndFlush(user);

        MvcResult login = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN))
                .andExpect(status().isOk())
                .andReturn();
        access = objectMapper.readTree(login.getResponse().getContentAsString())
                .get("access_token").asText();
        refresh = activeRefreshCookie(login).getValue();
    }

    @Test
    void meAcceptsAccessButRejectsRefreshAndMissingCredentials() throws Exception {
        mvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("email").value(JwtTokens.EMAIL))
                .andExpect(jsonPath("role").value("PARTICIPANT"));
        mvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + refresh))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/auth/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESET))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @MethodSource("com.example.story.testsupport.JwtTokens#invalidTokens")
    void malformedTokensNeverReachProtectedControllers(String token) throws Exception {
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/auth/reset")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESET))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", token == null ? "" : token)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRotatesTokenAndReplayRevokesTheFamily() throws Exception {
        MvcResult refreshed = mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", refresh)))
                .andExpect(status().isOk())
                .andReturn();

        String renewedAccess = objectMapper.readTree(refreshed.getResponse().getContentAsString())
                .get("access_token").asText();
        String rotatedRefresh = activeRefreshCookie(refreshed).getValue();
        assertThat(jwt.isAccessTokenValid(renewedAccess)).isTrue();
        assertThat(rotatedRefresh).isNotEqualTo(refresh);

        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", refresh)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", rotatedRefresh)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + renewedAccess))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void banningAnExistingSessionBlocksItPermanently() throws Exception {
        user.setBanned(true);
        users.saveAndFlush(user);
        assertSessionRejected();

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN))
                .andExpect(status().isUnauthorized());
        assertThat(passwords.matches(
                "Password123!",
                users.findById(user.getId()).orElseThrow().getPassword()
        )).isTrue();

        user.setBanned(false);
        users.saveAndFlush(user);
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isUnauthorized());

        MvcResult newLogin = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN))
                .andExpect(status().isOk())
                .andReturn();
        String newAccess = objectMapper.readTree(newLogin.getResponse().getContentAsString())
                .get("access_token").asText();
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + newAccess))
                .andExpect(status().isOk());
    }

    @Test
    void deletedAccountCannotUseExistingTokens() throws Exception {
        users.deleteById(user.getId());
        assertSessionRejected();
    }

    @Test
    void meAndRefreshUseCurrentDatabaseRole() throws Exception {
        user.setRole("ADMIN");
        users.saveAndFlush(user);
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("role").value("ADMIN"));

        MvcResult renewed = mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", refresh)))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(renewed.getResponse().getContentAsString())
                .get("access_token").asText();
        assertThat(io.jsonwebtoken.Jwts.parserBuilder()
                .setSigningKey(JwtTokens.KEY)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("role", String.class))
                .isEqualTo("ADMIN");
    }

    @Test
    void resetRequiresCurrentPasswordAndRevokesAllSessions() throws Exception {
        mvc.perform(put("/api/v1/auth/reset")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + refresh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESET))
                .andExpect(status().isUnauthorized());

        for (String body : new String[]{
                "{\"new_password\":\"NewPassword123!\"}",
                "{\"current_password\":\"wrong\",\"new_password\":\"NewPassword123!\"}",
                "{\"current_password\":\"Password123!\",\"new_password\":\"short\"}"
        }) {
            mvc.perform(put("/api/v1/auth/reset")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }

        mvc.perform(put("/api/v1/auth/reset")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESET))
                .andExpect(status().isOk())
                .andExpect(cookie().maxAge("refreshToken", 0));

        assertThat(passwords.matches(
                "NewPassword123!",
                users.findById(user.getId()).orElseThrow().getPassword()
        )).isTrue();
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", refresh)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginSignupAndLogoutPreserveFrontendContract() throws Exception {
        MvcResult login = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("access_token").isString())
                .andExpect(jsonPath("refresh_token").doesNotExist())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
                .andExpect(cookie().httpOnly("refreshToken", true))
                .andExpect(cookie().sameSite("refreshToken", "Lax"))
                .andReturn();
        String loginAccess = objectMapper.readTree(login.getResponse().getContentAsString())
                .get("access_token").asText();
        Cookie loginRefreshCookie = activeRefreshCookie(login);
        assertThat(loginRefreshCookie.getPath()).isEqualTo("/api/v1/auth");
        String loginRefresh = loginRefreshCookie.getValue();

        mvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"signup@example.com","password":"Password123!","first_name":"Test",
                                 "last_name":"User","birth_date":"2000-01-01","consent":true,"parent_consent":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("access_token").isString())
                .andExpect(jsonPath("refresh_token").doesNotExist())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(cookie().httpOnly("refreshToken", true));

        mvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie("refreshToken", loginRefresh)))
                .andExpect(status().isOk())
                .andExpect(cookie().maxAge("refreshToken", 0));
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + loginAccess))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutAllRevokesEverySessionForTheUser() throws Exception {
        MvcResult secondLogin = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN))
                .andExpect(status().isOk())
                .andReturn();
        String secondAccess = objectMapper.readTree(secondLogin.getResponse().getContentAsString())
                .get("access_token").asText();
        String secondRefresh = activeRefreshCookie(secondLogin).getValue();

        mvc.perform(post("/api/v1/auth/logout-all")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk());

        for (String token : new String[]{access, secondAccess}) {
            mvc.perform(get("/api/v1/auth/me")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
        for (String token : new String[]{refresh, secondRefresh}) {
            mvc.perform(post("/api/v1/auth/refresh")
                            .cookie(new Cookie("refreshToken", token)))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void corsAllowsOnlyConfiguredCredentialedOrigin() throws Exception {
        mvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        "http://localhost:3000"
                ))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS,
                        "true"
                ));

        mvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://attacker.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private static Cookie activeRefreshCookie(MvcResult result) {
        return java.util.Arrays.stream(result.getResponse().getCookies())
                .filter(cookie -> "refreshToken".equals(cookie.getName()))
                .filter(cookie -> "/api/v1/auth".equals(cookie.getPath()))
                .filter(cookie -> cookie.getValue() != null && !cookie.getValue().isBlank())
                .findFirst()
                .orElseThrow(() -> new AssertionError("Active refresh cookie is missing"));
    }

    private void assertSessionRejected() throws Exception {
        mvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/auth/reset")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESET))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("refreshToken", refresh)))
                .andExpect(status().isUnauthorized());
    }
}
