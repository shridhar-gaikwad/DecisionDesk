package com.decisiondesk.assistant.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The visitor chat page (FR-12): the same static HTML for every token; the page's script reads the token from
 * the URL and asks /api/public/assistant/{token} whether it is valid. Serving it never touches the database.
 * Strict CSP: only our own scripts, styles and API; any site may frame it (it is meant to be embedded).
 */
@RestController
public class ChatPageController {

    static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'none'",
            "script-src 'self'",
            "style-src 'self'",
            "connect-src 'self'",
            "img-src 'self' data:",
            "base-uri 'none'",
            "form-action 'none'",
            "frame-ancestors *");

    private final String page;

    public ChatPageController() {
        try (InputStream in = new ClassPathResource("static/widget/chat.html").getInputStream()) {
            this.page = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException("Chat page missing from the build", ex);
        }
    }

    @GetMapping({"/a/{token}", "/a/{token}/"})
    public ResponseEntity<String> chatPage(@PathVariable String token) {
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", CONTENT_SECURITY_POLICY)
                .header("Referrer-Policy", "no-referrer") // the token is in the URL: never send it onwards
                .header("X-Content-Type-Options", "nosniff")
                .body(page);
    }
}
