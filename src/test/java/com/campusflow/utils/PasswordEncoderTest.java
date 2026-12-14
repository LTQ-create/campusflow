package com.campusflow.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordEncoderTest {

    @Test
    void encodeAndMatchesShouldVerifyCorrectAndWrongPasswords() {
        String encoded = PasswordEncoder.encode("Campus@123");
        assertTrue(encoded.contains(":"));
        assertTrue(PasswordEncoder.matches(encoded, "Campus@123"));
        assertFalse(PasswordEncoder.matches(encoded, "WrongPass"));
    }

    @Test
    void matchesShouldVerifySeedSqlHash() {
        String seedHash = "63616d707573666c6f77736565647361:c82e871c2395e5dc2d6715e716f132c85e89320bc09b7b13e648ed98ab36aabf";
        assertTrue(PasswordEncoder.matches(seedHash, "Campus@123"));
        assertFalse(PasswordEncoder.matches(seedHash, "invalid"));
    }
}
