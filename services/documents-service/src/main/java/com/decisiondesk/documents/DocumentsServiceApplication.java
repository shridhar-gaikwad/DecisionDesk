package com.decisiondesk.documents;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Security here is intentionally not Spring Security's filter chain: the gateway is the only place a JWT is
 * decoded (docs: services/README.md). This service only issues tokens (register/login) and trusts the
 * X-Org-Id/X-User-Id/X-Role headers the gateway sets after validating one, so the usual auto-security is
 * switched off. ServletWebSecurityAutoConfiguration is the important exclusion: its default filter chain
 * requires HTTP Basic/form auth on every request and is NOT conditional on a JwtDecoder bean existing, so
 * without this exclusion it would lock even /api/auth/register behind Basic Auth (confirmed while building
 * this service: see the autoconfig source under spring-boot-security 4.1.3).
 */
@SpringBootApplication(exclude = {
        SecurityAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class,
        OAuth2ResourceServerAutoConfiguration.class,
        ServletWebSecurityAutoConfiguration.class
})
@ConfigurationPropertiesScan
public class DocumentsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocumentsServiceApplication.class, args);
    }
}
