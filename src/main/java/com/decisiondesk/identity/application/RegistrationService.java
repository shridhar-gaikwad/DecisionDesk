package com.decisiondesk.identity.application;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.decisiondesk.common.security.JwtTokenService;
import com.decisiondesk.common.security.JwtTokenService.IssuedToken;
import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;
import com.decisiondesk.identity.domain.Role;
import com.decisiondesk.identity.domain.Slugs;
import com.decisiondesk.identity.infrastructure.AppUser;
import com.decisiondesk.identity.infrastructure.AppUserRepository;
import com.decisiondesk.identity.infrastructure.Organization;
import com.decisiondesk.identity.infrastructure.OrganizationRepository;

/**
 * Registers a new organization together with its first admin user, in one transaction (FR-01),
 * and returns a JWT so the admin is logged in straight away.
 */
@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);
    private static final String EMAIL_UNIQUE_CONSTRAINT = "app_user_email_key";
    private static final int BCRYPT_MAX_BYTES = 72;
    private static final String SUFFIX_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final OrganizationRepository organizations;
    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService tokens;
    private final TransactionTemplate transaction;

    public RegistrationService(OrganizationRepository organizations, AppUserRepository users,
            PasswordEncoder passwordEncoder, JwtTokenService tokens, PlatformTransactionManager transactionManager) {
        this.organizations = organizations;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public Registration register(String organizationName, String email, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Password is too long.");
        }
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        String name = organizationName.strip();
        // Hash before the transaction: BCrypt is slow on purpose and should not hold a DB connection.
        String passwordHash = passwordEncoder.encode(password);

        Registration registration = transaction.execute(status -> {
            if (users.existsByEmail(normalizedEmail)) {
                throw new EmailAlreadyRegisteredException();
            }
            Organization organization = organizations.save(new Organization(name, availableSlug(name)));
            AppUser admin;
            try {
                admin = users.saveAndFlush(new AppUser(organization.getId(), normalizedEmail, passwordHash, Role.ADMIN));
            } catch (DataIntegrityViolationException ex) {
                // Two registrations with the same email at the same moment: the unique constraint decides.
                if (isEmailConflict(ex)) {
                    throw new EmailAlreadyRegisteredException();
                }
                throw ex;
            }
            IssuedToken token = tokens.issue(admin.getId(), organization.getId(), admin.getRole().name());
            return new Registration(organization.getId(), organization.getName(), admin.getId(), token);
        });

        log.info("Organization registered: orgId={}, userId={}", registration.organizationId(), registration.userId());
        return registration;
    }

    private String availableSlug(String name) {
        String base = Slugs.fromName(name);
        String slug = base;
        while (organizations.existsBySlug(slug)) {
            slug = Slugs.withSuffix(base, randomSuffix());
        }
        return slug;
    }

    private static String randomSuffix() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            suffix.append(SUFFIX_CHARS.charAt(random.nextInt(SUFFIX_CHARS.length())));
        }
        return suffix.toString();
    }

    private static boolean isEmailConflict(DataIntegrityViolationException ex) {
        String message = ex.getMostSpecificCause().getMessage();
        return message != null && message.contains(EMAIL_UNIQUE_CONSTRAINT);
    }

    /** Result of a registration. */
    public record Registration(UUID organizationId, String organizationName, UUID userId, IssuedToken token) {
    }
}
