package com.decisiondesk.identity.application;

import java.util.Locale;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.decisiondesk.common.security.JwtTokenService;
import com.decisiondesk.common.security.JwtTokenService.IssuedToken;
import com.decisiondesk.identity.infrastructure.AppUser;
import com.decisiondesk.identity.infrastructure.AppUserRepository;

/** Authenticates an existing admin by email and password and issues a JWT (FR-02). */
@Service
public class LoginService {

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService tokens;
    /** Checked when the email is unknown, so both failures take the same BCrypt time (no email enumeration). */
    private final String dummyHash;

    public LoginService(AppUserRepository users, PasswordEncoder passwordEncoder, JwtTokenService tokens) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional(readOnly = true)
    public IssuedToken login(String email, String password) {
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        AppUser user = users.findByEmail(normalizedEmail).orElse(null);
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        boolean matches = passwordEncoder.matches(password, hash);
        if (user == null || !matches) {
            throw new InvalidCredentialsException();
        }
        return tokens.issue(user.getId(), user.getOrganizationId(), user.getRole().name());
    }
}
