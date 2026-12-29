package com.decisiondesk.gateway;

import java.io.IOException;
import java.net.URI;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * Forwards every request to the service that owns its path, after the two security chains have run
 * (SecurityConfig). This is the one place path -> service routing lives, so adding a service later means
 * adding one prefix here, not touching the others.
 */
@RestController
public class ProxyController {

    /** Hop-by-hop headers that must never be forwarded verbatim (RFC 9110 §7.6.1), plus content-length,
     *  which RestClient recomputes from the body it actually sends. */
    private static final List<String> HEADERS_TO_DROP = List.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailers",
            "transfer-encoding", "upgrade", "content-length", "host");

    private final RestClient restClient = RestClient.create();
    private final GatewayProperties properties;

    public ProxyController(GatewayProperties properties) {
        this.properties = properties;
    }

    @RequestMapping("/api/auth/**")
    public ResponseEntity<byte[]> auth(HttpServletRequest request) throws IOException {
        return forward(request, properties.documentsServiceUrl());
    }

    @RequestMapping("/api/me")
    public ResponseEntity<byte[]> me(HttpServletRequest request) throws IOException {
        return forward(request, properties.documentsServiceUrl());
    }

    @RequestMapping("/api/documents/**")
    public ResponseEntity<byte[]> documents(HttpServletRequest request) throws IOException {
        return forward(request, properties.documentsServiceUrl());
    }

    @RequestMapping("/api/assistant/**")
    public ResponseEntity<byte[]> assistantConfig(HttpServletRequest request) throws IOException {
        return forward(request, properties.documentsServiceUrl());
    }

    @RequestMapping("/api/usage")
    public ResponseEntity<byte[]> usage(HttpServletRequest request) throws IOException {
        return forward(request, properties.auditServiceUrl());
    }

    @RequestMapping({"/api/ask", "/api/public/**", "/a/**", "/widget/**", "/demo/**"})
    public ResponseEntity<byte[]> assistant(HttpServletRequest request) throws IOException {
        return forward(request, properties.assistantServiceUrl());
    }

    private ResponseEntity<byte[]> forward(HttpServletRequest request, String targetBaseUrl) throws IOException {
        URI target = URI.create(targetBaseUrl + request.getRequestURI()
                + (request.getQueryString() != null ? "?" + request.getQueryString() : ""));
        byte[] body = request.getInputStream().readAllBytes();

        RestClient.RequestBodySpec spec = restClient.method(HttpMethod.valueOf(request.getMethod())).uri(target);
        copyIncomingHeaders(request, spec);
        addResolvedTenantHeaders(spec);

        return spec.body(body.length > 0 ? body : new byte[0])
                .exchange((req, resp) -> {
                    byte[] responseBody = resp.getBody().readAllBytes();
                    HttpHeaders headers = new HttpHeaders();
                    resp.getHeaders().forEach((name, values) -> {
                        if (!HEADERS_TO_DROP.contains(name.toLowerCase(Locale.ROOT))) {
                            headers.addAll(name, values);
                        }
                    });
                    return ResponseEntity.status(resp.getStatusCode()).headers(headers).body(responseBody);
                });
    }

    private void copyIncomingHeaders(HttpServletRequest request, RestClient.RequestBodySpec spec) {
        Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (HEADERS_TO_DROP.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            Enumeration<String> values = request.getHeaders(name);
            while (values.hasMoreElements()) {
                spec.header(name, values.nextElement());
            }
        }
    }

    /** Admin routes only: the downstream service trusts these because only the gateway can set them
     *  (services are not reachable from outside the compose network). */
    private void addResolvedTenantHeaders(RestClient.RequestBodySpec spec) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            spec.header("X-Org-Id", jwt.getClaimAsString("org_id"));
            spec.header("X-User-Id", jwt.getSubject());
            spec.header("X-Role", jwt.getClaimAsString("role"));
        }
    }
}
