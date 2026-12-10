package com.truholdem.security;

import com.truholdem.config.AppProperties;
import com.truholdem.model.User;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

@Component
public class JwtUtil {

    private static final Logger logger = LoggerFactory.getLogger(JwtUtil.class);

    /** The claim naming the account a token was issued to. */
    private static final String ACCOUNT_CLAIM = "uid";

    private final AppProperties appProperties;
    private final SecretKey secretKey;

    public JwtUtil(AppProperties appProperties) {
        this.appProperties = appProperties;
        this.secretKey = buildSecretKey(appProperties.getJwt().getSecret());
    }

    public String generateToken(UserDetails userDetails) {
        return generateTokenWithClaims(userDetails, Map.of());
    }

    public String generateTokenWithClaims(UserDetails userDetails, Map<String, Object> extraClaims) {
        Map<String, Object> claims = new HashMap<>(extraClaims);
        if (userDetails instanceof User user && user.getId() != null) {
            claims.put(ACCOUNT_CLAIM, user.getId().toString());
        }
        return createToken(claims, userDetails.getUsername());
    }

    private String createToken(Map<String, Object> claims, String subject) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + appProperties.getJwt().getExpiration());

        return Jwts.builder()
                .setClaims(claims)
                .setSubject(subject)
                .setIssuedAt(now)
                .setExpiration(expiryDate)
                .signWith(secretKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public String generateRefreshToken(String username) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + appProperties.getJwt().getRefreshExpiration());

        return Jwts.builder()
                .setSubject(username)
                .setIssuedAt(now)
                .setExpiration(expiryDate)
                .signWith(secretKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public Boolean validateToken(String token, UserDetails userDetails) {
        try {
            final String username = getUsernameFromToken(token);
            return username.equals(userDetails.getUsername()) && !isTokenExpired(token)
                    && isForAccount(token, userDetails) && isNotSignedOut(token, userDetails);
        } catch (JwtException e) {
            logger.warn("JWT validation failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Whether a token was issued to this very account, and not to an earlier one of the
     * same name: a username is free again once its account is removed, and a token
     * outlives the account it was issued to.
     */
    private boolean isForAccount(String token, UserDetails userDetails) {
        if (!(userDetails instanceof User user) || user.getId() == null) {
            return true;
        }
        String account = getClaimFromToken(token, claims -> claims.get(ACCOUNT_CLAIM, String.class));
        return user.getId().toString().equals(account);
    }

    /** Whether a token was issued after the account was last signed out everywhere, if ever. */
    private boolean isNotSignedOut(String token, UserDetails userDetails) {
        if (!(userDetails instanceof User user) || user.getSignedOutAt() == null) {
            return true;
        }
        Date issued = getIssuedAtDateFromToken(token);
        return user.isSignInValid(issued == null ? null : issued.toInstant());
    }

    public Boolean validateToken(String token) {
        try {
            Jwts.parserBuilder()
                    .setSigningKey(secretKey)
                    .build()
                    .parseClaimsJws(token);
            return true;
        } catch (JwtException e) {
            logger.warn("JWT validation failed: {}", e.getMessage());
            return false;
        }
    }

    public String getUsernameFromToken(String token) {
        return getClaimFromToken(token, Claims::getSubject);
    }

    public Date getExpirationDateFromToken(String token) {
        return getClaimFromToken(token, Claims::getExpiration);
    }

    public Date getIssuedAtDateFromToken(String token) {
        return getClaimFromToken(token, Claims::getIssuedAt);
    }

    public <T> T getClaimFromToken(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = getAllClaimsFromToken(token);
        return claimsResolver.apply(claims);
    }

    private Claims getAllClaimsFromToken(String token) {
        try {
            return Jwts.parserBuilder()
                    .setSigningKey(secretKey)
                    .build()
                    .parseClaimsJws(token)
                    .getBody();
        } catch (ExpiredJwtException e) {
            logger.debug("JWT token is expired: {}", e.getMessage());
            throw e;
        } catch (UnsupportedJwtException e) {
            logger.error("JWT token is unsupported: {}", e.getMessage());
            throw e;
        } catch (MalformedJwtException e) {
            logger.error("JWT token is malformed: {}", e.getMessage());
            throw e;
        } catch (SignatureException e) {
            logger.error("JWT signature does not match locally computed signature: {}", e.getMessage());
            throw e;
        } catch (IllegalArgumentException e) {
            logger.error("JWT token compact of handler are invalid: {}", e.getMessage());
            throw e;
        }
    }

    private Boolean isTokenExpired(String token) {
        final Date expiration = getExpirationDateFromToken(token);
        return expiration.before(new Date());
    }

    public Boolean canTokenBeRefreshed(String token) {
        return !isTokenExpired(token);
    }

    public Instant getTokenExpiration() {
        return Instant.now().plusMillis(appProperties.getJwt().getExpiration());
    }

    public Instant getRefreshTokenExpiration() {
        return Instant.now().plusMillis(appProperties.getJwt().getRefreshExpiration());
    }
    /**
     * Builds a secure secret key for JWT signing.
     * Validates that the secret meets minimum security requirements.
     *
     * @param secret The JWT secret string
     * @return SecretKey for signing JWTs
     * @throws IllegalStateException if secret is null, empty, or too short
     */
    private SecretKey buildSecretKey(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                "JWT secret is not configured. Set JWT_SECRET environment variable with at least 32 characters."
            );
        }

        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);

        if (bytes.length < 32) {
            throw new IllegalStateException(
                String.format("JWT secret is too short (%d bytes). Minimum 32 bytes (256 bits) required for HS256. " +
                    "Set JWT_SECRET environment variable with a secure random string of at least 32 characters.",
                    bytes.length)
            );
        }

        logger.info("JWT secret configured with {} bytes key length", bytes.length);
        return Keys.hmacShaKeyFor(bytes);
    }
}
