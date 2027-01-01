package com.decisiondesk.audit.questionlog;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.audit.security.CurrentTenant;
import com.decisiondesk.audit.security.TenantContext;
import com.decisiondesk.audit.web.ApiException;
import com.decisiondesk.audit.web.ErrorCode;

/** Assistant usage for the dashboard, ported from the monolith's assistant.api.UsageController:
 * counts by outcome and recent questions. Tenant comes from the gateway-forwarded headers, not a JWT. */
@RestController
public class UsageController {

    private static final int RECENT_LIMIT = 20;

    private final UsageRepository usage;
    private final CurrentTenant currentTenant;

    public UsageController(UsageRepository usage, CurrentTenant currentTenant) {
        this.usage = usage;
        this.currentTenant = currentTenant;
    }

    /** {@code days}: 1-90, default 30 (counted back from now, UTC). */
    @GetMapping("/api/usage")
    public UsageResponse usage(@RequestParam(defaultValue = "30") int days) {
        if (days < 1 || days > 90) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "days must be between 1 and 90.");
        }
        TenantContext tenant = currentTenant.get();
        Instant now = Instant.now();
        Instant since = now.minus(days, ChronoUnit.DAYS);
        UsageRepository.Totals totals = usage.totals(tenant.orgId(), since);
        List<UsageRepository.RecentQuestion> recent = usage.recent(tenant.orgId(), since, RECENT_LIMIT);
        return new UsageResponse(LocalDate.ofInstant(since, ZoneOffset.UTC), LocalDate.ofInstant(now, ZoneOffset.UTC),
                days, totals.asked(), totals.answered(), totals.unanswered(), totals.needsReview(), totals.errors(),
                totals.avgLatencyMs(), recent);
    }

    public record UsageResponse(LocalDate from, LocalDate to, int days, long asked, long answered, long unanswered,
            long needsReview, long errors, long avgLatencyMs, List<UsageRepository.RecentQuestion> recent) {
    }
}
