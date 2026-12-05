package com.decisiondesk.common.web;

import java.net.URI;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Stable error codes returned in the {@code code} field of every problem+json response (docs/07-api.md).
 * Clients branch on the code, never on the human-readable text.
 */
public enum ErrorCode {

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Invalid request"),
    AUTH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Authentication required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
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
    QUESTION_EMPTY(HttpStatus.BAD_REQUEST, "Empty question"),
    QUESTION_TOO_LONG(HttpStatus.BAD_REQUEST, "Question too long"),
    LLM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Assistant temporarily unavailable"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    REQUEST_FAILED(HttpStatus.BAD_REQUEST, "Request failed"),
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

    /** Problem type URI, e.g. https://decisiondesk.local/errors/email-already-registered. */
    public URI type() {
        return URI.create(TYPE_BASE + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** Code for errors raised by the framework itself (bad JSON, unknown path, wrong method...). */
    public static ErrorCode forStatus(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> VALIDATION_FAILED;
            case 401 -> AUTH_TOKEN_INVALID;
            case 403 -> ACCESS_DENIED;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 413 -> PDF_SIZE_LIMIT_EXCEEDED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status.is5xxServerError() ? INTERNAL_ERROR : REQUEST_FAILED;
        };
    }
}
