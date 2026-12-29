package com.talentpipe.security;

import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Equalizes BCrypt verification latency when a login lookup misses, reducing
 * timing-based account enumeration across both company and candidate sign-in.
 */
@Component
public class TimingEqualizer {

    private final PasswordEncoder passwordEncoder;
    private final String dummyHash;

    public TimingEqualizer(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = passwordEncoder;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public void equalize(String rawPassword) {
        passwordEncoder.matches(rawPassword == null ? "" : rawPassword, dummyHash);
    }
}
