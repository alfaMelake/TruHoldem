package com.truholdem.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Date;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.truholdem.config.AppProperties;
import com.truholdem.model.User;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

@DisplayName("Sign-in tokens")
class JwtUtilTest {

    private static final String SECRET = "testSecretKeyForTesting_AtLeast32Chars_LongEnough_ForHS256!!";

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret(SECRET);
        properties.getJwt().setExpiration(3_600_000);
        jwtUtil = new JwtUtil(properties);
    }

    private static User account(String username) {
        User user = new User(username, "+251911234567", "hash");
        user.setId(UUID.randomUUID());
        return user;
    }

    @Test
    @DisplayName("are good for the account they were issued to")
    void goodForItsAccount() {
        User abebe = account("abebe");
        String token = jwtUtil.generateToken(abebe);

        assertThat(jwtUtil.getUsernameFromToken(token)).isEqualTo("abebe");
        assertThat(jwtUtil.validateToken(token, abebe)).isTrue();
    }

    @Test
    @DisplayName("are no good for a later account of the same name")
    void notForALaterAccountOfTheSameName() {
        String token = jwtUtil.generateToken(account("abebe"));

        // The first abebe's account was removed, and somebody else took the name.
        assertThat(jwtUtil.validateToken(token, account("abebe"))).isFalse();
    }

    @Test
    @DisplayName("from before tokens named their account are no good")
    void notFromBeforeTokensNamedTheirAccount() {
        String old = Jwts.builder().setSubject("abebe").setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();

        assertThat(jwtUtil.validateToken(old, account("abebe"))).isFalse();
    }

    @Test
    @DisplayName("do not carry the phone number")
    void doNotCarryThePhoneNumber() {
        String payload = jwtUtil.generateToken(account("abebe")).split("\\.")[1];

        assertThat(new String(java.util.Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8))
                .contains("abebe").doesNotContain("911234567");
    }
}
