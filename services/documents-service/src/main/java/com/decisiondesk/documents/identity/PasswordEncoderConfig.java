package com.decisiondesk.documents.identity;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.decisiondesk.documents.config.DocumentsProperties;

@Configuration(proxyBeanMethods = false)
public class PasswordEncoderConfig {

    @Bean
    PasswordEncoder passwordEncoder(DocumentsProperties properties) {
        return new BCryptPasswordEncoder(properties.bcryptStrength());
    }
}
