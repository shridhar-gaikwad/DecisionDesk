package com.decisiondesk.audit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * No security exclusions needed here (unlike documents-service): this service has no
 * spring-boot-starter-security-oauth2-resource-server dependency, so Spring Security is never on
 * the classpath and ServletWebSecurityAutoConfiguration never runs. Tenant identity comes only
 * from X-Org-Id/X-User-Id/X-Role, which TenantHeaderFilter trusts because the gateway is the only
 * caller that can set them from a validated JWT.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AuditServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuditServiceApplication.class, args);
    }
}
