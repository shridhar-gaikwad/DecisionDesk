package com.decisiondesk.documents.security;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Trusts X-Org-Id / X-User-Id / X-Role on every request except the public auth endpoints and the
 * service-to-service /internal/** routes. Safe only because this service is not reachable from outside the
 * compose network — the gateway is the one caller that can set these headers from a real JWT.
 */
@Component
@Order(1)
public class TenantHeaderFilter extends OncePerRequestFilter {

    public static final String ATTR_TENANT = "documents.tenant";

    private static final String[] SKIP_PREFIXES = {"/api/auth/", "/internal/", "/actuator/"};

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        for (String prefix : SKIP_PREFIXES) {
            if (path.startsWith(prefix)) {
                chain.doFilter(request, response);
                return;
            }
        }
        String orgId = request.getHeader("X-Org-Id");
        String userId = request.getHeader("X-User-Id");
        String role = request.getHeader("X-Role");
        if (orgId == null || userId == null || role == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write(
                    "{\"code\":\"AUTH_TOKEN_INVALID\",\"detail\":\"Please log in again.\"}");
            return;
        }
        try {
            request.setAttribute(ATTR_TENANT, new TenantContext(UUID.fromString(orgId), UUID.fromString(userId), role));
        } catch (IllegalArgumentException ex) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write(
                    "{\"code\":\"AUTH_TOKEN_INVALID\",\"detail\":\"Please log in again.\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
