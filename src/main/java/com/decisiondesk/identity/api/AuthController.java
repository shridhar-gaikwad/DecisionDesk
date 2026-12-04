package com.decisiondesk.identity.api;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.common.security.JwtTokenService.IssuedToken;
import com.decisiondesk.identity.application.LoginService;
import com.decisiondesk.identity.application.RegistrationService;
import com.decisiondesk.identity.application.RegistrationService.Registration;

/** Public authentication endpoints (docs/07-api.md). */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;

    public AuthController(RegistrationService registrationService, LoginService loginService) {
        this.registrationService = registrationService;
        this.loginService = loginService;
    }

    /** Creates an organization and its admin user; returns a JWT (201). Duplicate email: 409. */
    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        Registration registration = registrationService.register(
                request.organizationName(), request.email(), request.password());
        RegisterResponse body = new RegisterResponse(
                registration.token().value(),
                registration.token().expiresInSeconds(),
                new OrganizationSummary(registration.organizationId(), registration.organizationName()));
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    /** Authenticates an existing admin; returns a JWT (200). Wrong email/password: 401. */
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        IssuedToken token = loginService.login(request.email(), request.password());
        return ResponseEntity.ok(new LoginResponse(token.value(), token.expiresInSeconds()));
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 120) String organizationName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72) String password) {

        @Override
        public String toString() {
            return "RegisterRequest[organizationName=" + organizationName + ", email=" + email + ", password=***]";
        }
    }

    public record RegisterResponse(String accessToken, long expiresIn, OrganizationSummary organization) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72) String password) {

        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=***]";
        }
    }

    public record LoginResponse(String accessToken, long expiresIn) {
    }

    public record OrganizationSummary(UUID id, String name) {
    }
}
