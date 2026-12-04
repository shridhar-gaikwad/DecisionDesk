package com.decisiondesk.assistant.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.decisiondesk.assistant.infrastructure.Assistant.StoredToken;
import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Assistant tokens (docs/08-security.md): 32 random bytes, URL-safe base64 (43 chars).
 * Stored as SHA-256 hex for lookup and AES-256-GCM ciphertext so the dashboard can show the URL again.
 */
@Component
public class AssistantTokens {

    private static final int TOKEN_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int PREFIX_LENGTH = 6;
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom random = new SecureRandom();
    private final SecretKey key;

    public AssistantTokens(DecisionDeskProperties properties) {
        this.key = aesKey(properties.assistant().tokenEncryptionKey());
    }

    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }

    public StoredToken store(String token) {
        return new StoredToken(hash(token), encrypt(token), token.substring(0, PREFIX_LENGTH));
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Cheap shape check before touching the database: 43 URL-safe base64 characters. */
    public static boolean looksValid(String token) {
        return token != null && token.length() == 43 && token.matches("[A-Za-z0-9_-]+");
    }

    /** First characters only, for logs (docs/07-api.md: masked after 6 characters). */
    public static String mask(String token) {
        return token == null || token.length() < PREFIX_LENGTH ? "***" : token.substring(0, PREFIX_LENGTH) + "…";
    }

    String encrypt(String token) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV_BYTES + encrypted.length)
                    .put(iv).put(encrypted).array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not encrypt the assistant token", ex);
        }
    }

    public String decrypt(String ciphertext) {
        try {
            byte[] data = Base64.getDecoder().decode(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES));
            return new String(cipher.doFinal(data, IV_BYTES, data.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Could not decrypt the assistant token (was ASSISTANT_TOKEN_KEY changed?)", ex);
        }
    }

    private static SecretKey aesKey(String base64) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("ASSISTANT_TOKEN_KEY must be base64", ex);
        }
        if (bytes.length != 32) {
            throw new IllegalStateException("ASSISTANT_TOKEN_KEY must decode to exactly 32 bytes; got " + bytes.length);
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
