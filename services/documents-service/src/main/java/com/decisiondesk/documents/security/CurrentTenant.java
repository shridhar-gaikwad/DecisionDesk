package com.decisiondesk.documents.security;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Component;

/** Reads the TenantContext TenantHeaderFilter already resolved and attached to this request. */
@Component
public class CurrentTenant {

    private final HttpServletRequest request;

    public CurrentTenant(HttpServletRequest request) {
        this.request = request;
    }

    public TenantContext get() {
        TenantContext tenant = (TenantContext) request.getAttribute(TenantHeaderFilter.ATTR_TENANT);
        if (tenant == null) {
            throw new IllegalStateException("No tenant on this request — is it behind TenantHeaderFilter?");
        }
        return tenant;
    }
}
