package com.decisiondesk.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Same split as the monolith (docs/08-security.md), now enforced at the one public edge instead of inside each
 * service: visitor routes (assistant token, checked downstream by Assistant Service) never touch JWT processing;
 * everything else needs a valid admin JWT, decoded here once and forwarded as X-Org-Id/X-User-Id/X-Role headers.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    static final String[] VISITOR_PATHS = {"/api/public/**", "/api/ask", "/a/**", "/widget/**", "/demo/**"};
    private static final String[] PUBLIC_ADMIN_PATHS = {
            "/actuator/health/**", "/actuator/info",
            "/api/auth/register", "/api/auth/login"
    };

    @Bean
    @Order(1)
    SecurityFilterChain visitorChain(HttpSecurity http) throws Exception {
        http.securityMatcher(VISITOR_PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .headers(headers -> headers.frameOptions(frame -> frame.disable()));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain adminChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_ADMIN_PATHS).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(jwt -> {}));
        return http.build();
    }
}
