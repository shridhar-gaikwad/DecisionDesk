package com.decisiondesk.api;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simple endpoint to confirm the application is running.
 */
@RestController
@RequestMapping("/api")
public class InfoController {

    private final String applicationName;

    public InfoController(@Value("${spring.application.name}") String applicationName) {
        this.applicationName = applicationName;
    }

    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of(
                "application", applicationName,
                "status", "UP",
                "javaVersion", Runtime.version().toString());
    }
}
