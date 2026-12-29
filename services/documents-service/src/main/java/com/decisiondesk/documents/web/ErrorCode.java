package com.decisiondesk.documents.web;

import java.net.URI;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/** Stable error codes returned in the {@code code} field of every problem+json response. */
public enum ErrorCode {

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Invalid request"),
    AUTH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Authentication required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found"),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "Email already registered"),
    UNSUPPORTED_FILE_TYPE(HttpStatus.UNPROCESSABLE_CONTENT, "Unsupported file type"),
    PDF_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid PDF"),
    PDF_ENCRYPTED(HttpStatus.UNPROCESSABLE_CONTENT, "Encrypted PDF"),
    PDF_EMPTY(HttpStatus.UNPROCESSABLE_CONTENT, "Empty PDF"),
    PDF_PAGE_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_CONTENT, "PDF has too many pages"),
    PDF_SIZE_LIMIT_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE, "PDF is too large"),
    DOCUMENT_LIMIT_REACHED(HttpStatus.CONFLICT, "Document limit reached"),
    DOCUMENT_DUPLICATE(HttpStatus.CONFLICT, "Duplicate document"),
    DOCUMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Document not found"),
    DOCUMENT_STATE_CONFLICT(HttpStatus.CONFLICT, "Document is not in a state that allows this"),
    ASSISTANT_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Invalid assistant link"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error");

    private static final String TYPE_BASE = "https://decisiondesk.local/errors/";

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }

    public URI type() {
        return URI.create(TYPE_BASE + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    public static ErrorCode forStatus(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> VALIDATION_FAILED;
            case 401 -> AUTH_TOKEN_INVALID;
            case 404 -> NOT_FOUND;
            case 413 -> PDF_SIZE_LIMIT_EXCEEDED;
            default -> status.is5xxServerError() ? INTERNAL_ERROR : VALIDATION_FAILED;
        };
    }
}
