package com.decisiondesk.common.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Two stateless chains (docs/08-security.md): visitor routes authenticated by the assistant token in the endpoint,
 * and admin routes that accept only a bearer JWT. No sessions, cookies, form or basic login, so no CSRF.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    /** Reachable without a token. Everything else needs a valid admin JWT. */
    private static final String[] PUBLIC_PATHS = {
            "/api/info",
            "/actuator/health/**",
            "/actuator/info",
            "/v3/api-docs/**",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/error",
            // Dashboard SPA (P8): the built shell and its client-side routes. The JS itself attaches the JWT
            // to each /api/... call; the shell has to load before there is one to attach.
            "/",
            "/index.html",
            "/assets/**",
            "/login",
            "/register",
            "/documents",
            "/assistant",
            "/usage"
    };

    /** Visitor routes: the assistant token is checked by the endpoint itself; JWTs are not read here. */
    private static final String[] VISITOR_PATHS = {
            "/api/public/**",
            "/api/ask",
            "/a/**",
            "/widget/**",
            "/demo/**"
    };

    /**
     * Visitor chain (docs/08-security.md): no JWT processing, so an admin token gains nothing here and
     * an assistant token can never reach admin routes. Frame options are off here; the chat page sets its own CSP
     * (frame-ancestors *) so other sites can embed it.
     */
    @Bean
    @Order(1)
    SecurityFilterChain visitorSecurity(HttpSecurity http, SecurityProblemHandler problems) throws Exception {
        http
                .securityMatcher(VISITOR_PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .headers(headers -> headers.frameOptions(frame -> frame.disable()))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems));
        return http.build();
    }

    /** Admin chain: everything not matched above. Frames are denied (Spring Security default). */
    @Bean
    @Order(2)
    SecurityFilterChain adminApiSecurity(HttpSecurity http, SecurityProblemHandler problems) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/register").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder(DecisionDeskProperties properties) {
        return new BCryptPasswordEncoder(properties.security().bcryptStrength());
    }

    /** The JWT "role" claim (e.g. ADMIN) becomes the authority ROLE_ADMIN. */
    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(JwtTokenService.ROLE_CLAIM);
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
