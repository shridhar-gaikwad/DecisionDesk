package com.decisiondesk.assistant.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.assistant.infrastructure.UsageRepository;
import com.decisiondesk.assistant.infrastructure.UsageRepository.RecentQuestion;
import com.decisiondesk.assistant.infrastructure.UsageRepository.Totals;
import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;

/** Assistant usage for the dashboard (FR-21): counts by outcome and recent questions. Tenant from the JWT. */
@RestController
public class UsageController {

    private static final int RECENT_LIMIT = 20;

    private final UsageRepository usage;

    public UsageController(UsageRepository usage) {
        this.usage = usage;
    }

    /** {@code days}: 1–90, default 30 (counted back from now, UTC). */
    @GetMapping("/api/usage")
    public UsageResponse usage(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "30") int days) {
        if (days < 1 || days > 90) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "days must be between 1 and 90.");
        }
        TenantContext tenant = TenantContext.fromJwt(jwt);
        Instant now = Instant.now();
        Instant since = now.minus(days, ChronoUnit.DAYS);
        Totals totals = usage.totals(tenant.orgId(), since);
        List<RecentQuestion> recent = usage.recent(tenant.orgId(), since, RECENT_LIMIT);
        return new UsageResponse(LocalDate.ofInstant(since, ZoneOffset.UTC), LocalDate.ofInstant(now, ZoneOffset.UTC),
                days, totals.asked(), totals.answered(), totals.unanswered(), totals.needsReview(), totals.errors(),
                totals.avgLatencyMs(), recent);
    }

    public record UsageResponse(LocalDate from, LocalDate to, int days, long asked, long answered, long unanswered,
            long needsReview, long errors, long avgLatencyMs, List<RecentQuestion> recent) {
    }
}
