package com.example.story.security;

import com.example.story.repository.UserRepository;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            JwtService.AccessTokenClaims claims = null;
            try {
                claims = jwtService.extractAccessTokenClaims(header.substring(7));
            } catch (JwtException | IllegalArgumentException exception) {
                // Leave invalid credentials unauthenticated; protected routes return 401.
            }
            if (claims != null && !userRepository.isAuthSessionRevokedOrExpired(claims.sessionId())) {
                userRepository.findByEmail(claims.subject())
                        .filter(currentUser -> !Boolean.TRUE.equals(currentUser.getBanned()))
                        .ifPresent(currentUser -> {
                            var authorities = new ArrayList<SimpleGrantedAuthority>();
                            userRepository.findRoleNamesByEmail(currentUser.getEmail()).stream()
                                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                                    .forEach(authorities::add);
                            userRepository.findPermissionNamesByEmail(currentUser.getEmail()).stream()
                                    .map(SimpleGrantedAuthority::new)
                                    .forEach(authorities::add);
                            if (authorities.isEmpty()) {
                                return;
                            }
                            var details = User.withUsername(currentUser.getEmail())
                                    .password("")
                                    .authorities(authorities)
                                    .build();
                            var authentication = new UsernamePasswordAuthenticationToken(
                                    details, null, details.getAuthorities());
                            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                        });
            }
        }
        filterChain.doFilter(request, response);
    }
}
