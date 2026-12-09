package com.creatorcoach.config;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts Instagram access tokens before they reach the database (AES-256-GCM).
 * Used as a JPA converter; Spring Boot lets Hibernate obtain it as a Spring bean.
 */
@Component
@Converter
public class TokenCipher implements AttributeConverter<String, String> {

    private static final Logger log = LoggerFactory.getLogger(TokenCipher.class);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(AppProperties props) {
        byte[] raw = Base64.getDecoder().decode(props.security().tokenEncryptionKey());
        if (raw.length != 32) {
            throw new IllegalStateException("app.security.token-encryption-key must be a base64 encoded 32-byte key");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    @Override
    public String convertToDatabaseColumn(String plain) {
        if (plain == null) return null;
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] enc = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + enc.length).put(iv).put(enc).array());
        } catch (Exception e) {
            throw new IllegalStateException("Token encryption failed", e);
        }
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        if (stored == null) return null;
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            byte[] dec = cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
            return new String(dec, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Key mismatch (e.g. key rotated). Return null so the account still loads;
            // reconnecting via OAuth will re-encrypt with the current key.
            log.warn("Token decryption failed — key may have changed. Account token cleared; user must reconnect.", e);
            return null;
        }
    }
}
